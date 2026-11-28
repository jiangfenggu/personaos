package com.personaos.feishu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.channel.MessageChannel;
import com.personaos.channel.MessageChannelException;
import com.personaos.channel.OutboundMessageRequest;
import com.personaos.channel.OutboundMessageResult;
import com.personaos.config.PersonaProperties;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 飞书消息通道。
 *
 * <p>通过飞书开放平台自建应用接口发送文本消息。发送前会获取并缓存 {@code tenant_access_token}；token 过期或缺失时自动刷新。该适配器只处理外发，
 * 不处理飞书事件订阅入站。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeishuMessageChannel implements MessageChannel {

  /** 飞书通道名。 */
  public static final String CHANNEL = "FEISHU";

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private final PersonaProperties properties;
  private final ObjectMapper objectMapper;
  private volatile String cachedTenantAccessToken;
  private volatile LocalDateTime tokenExpiresAt;

  /**
   * 返回统一通道名。
   *
   * @return `FEISHU`
   */
  @Override
  public String channel() {
    return CHANNEL;
  }

  /**
   * 发送飞书文本消息。
   *
   * <p>请求中的 {@code toId} 会作为 {@code receive_id}，其类型由 {@code personaos.feishu.receive-id-type} 控制，默认
   * {@code open_id}。
   *
   * @param request 统一外发消息请求
   * @return 统一发送结果
   */
  @Override
  public OutboundMessageResult send(OutboundMessageRequest request) {
    OutboundMessageRequest normalized = request.withDefaults();
    if (!enabled()) {
      throw failure(normalized, 0, false, disabledReason(), null);
    }
    if (!StringUtils.hasText(normalized.toId())) {
      throw failure(normalized, 0, false, "feishu receive_id 不能为空", null);
    }
    try {
      String token = tenantAccessToken();
      Request httpRequest =
          new Request.Builder()
              .url(
                  trimTrailingSlash(config().getBaseUrl())
                      + "/open-apis/im/v1/messages?receive_id_type="
                      + receiveIdType())
              .addHeader("Authorization", "Bearer " + token)
              .addHeader("Content-Type", "application/json")
              .post(
                  RequestBody.create(
                      objectMapper.writeValueAsString(messageBody(normalized)), JSON))
              .build();
      try (Response response = client().newCall(httpRequest).execute()) {
        String responseBody = response.body() == null ? "" : response.body().string();
        if (!response.isSuccessful()) {
          throw failure(
              normalized,
              response.code(),
              retryable(response.code()),
              "feishu returned status " + response.code() + ": " + responseBody,
              null);
        }
        JsonNode root = objectMapper.readTree(responseBody);
        int code = root.path("code").asInt(-1);
        if (code != 0) {
          throw failure(
              normalized,
              response.code(),
              false,
              "feishu returned code " + code + ": " + root.path("msg").asText(),
              null);
        }
        String messageId = root.path("data").path("message_id").asText("ok");
        log.info(
            "[feishu] send ok requestId={} receiveId={} messageId={}",
            normalized.requestId(),
            normalized.toId(),
            messageId);
        return new OutboundMessageResult(
            CHANNEL, true, response.code(), normalized.requestId(), messageId, 1);
      }
    } catch (MessageChannelException e) {
      throw e;
    } catch (Exception e) {
      throw failure(normalized, 0, true, "feishu transport result unavailable", null);
    }
  }

  /**
   * 判断是否启用。
   *
   * @return 返回值
   */
  private boolean enabled() {
    PersonaProperties.FeishuConfig config = properties.getFeishu();
    return config.isEnabled()
        && StringUtils.hasText(config.getAppId())
        && StringUtils.hasText(config.getAppSecret());
  }

  /**
   * 返回禁用态响应（Reason）。
   *
   * @return 返回值
   */
  private String disabledReason() {
    return "feishu channel is not configured, set personaos.feishu.enabled=true with"
               + " app-id/app-secret";
  }

  private synchronized String tenantAccessToken() throws Exception {
    if (StringUtils.hasText(cachedTenantAccessToken)
        && tokenExpiresAt != null
        && LocalDateTime.now().isBefore(tokenExpiresAt.minusSeconds(60))) {
      return cachedTenantAccessToken;
    }
    ObjectNode body = objectMapper.createObjectNode();
    body.put("app_id", config().getAppId());
    body.put("app_secret", config().getAppSecret());
    Request request =
        new Request.Builder()
            .url(
                trimTrailingSlash(config().getBaseUrl())
                    + "/open-apis/auth/v3/tenant_access_token/internal")
            .post(RequestBody.create(objectMapper.writeValueAsString(body), JSON))
            .build();
    try (Response response = client().newCall(request).execute()) {
      String responseBody = response.body() == null ? "" : response.body().string();
      if (!response.isSuccessful()) {
        throw new IllegalStateException(
            "tenant_access_token status " + response.code() + ": " + responseBody);
      }
      JsonNode root = objectMapper.readTree(responseBody);
      if (root.path("code").asInt(-1) != 0) {
        throw new IllegalStateException(
            "tenant_access_token code "
                + root.path("code").asInt()
                + ": "
                + root.path("msg").asText());
      }
      cachedTenantAccessToken = root.path("tenant_access_token").asText();
      int expiresIn = Math.max(60, root.path("expire").asInt(7200));
      tokenExpiresAt = LocalDateTime.now().plusSeconds(expiresIn);
      return cachedTenantAccessToken;
    }
  }

  /**
   * 消息相关（Body）。
   *
   * @param request 参数
   * @return 返回值
   * @throws Exception 可能抛出
   */
  private ObjectNode messageBody(OutboundMessageRequest request) throws Exception {
    ObjectNode body = objectMapper.createObjectNode();
    body.put("receive_id", request.toId());
    body.put("msg_type", "text");
    ObjectNode content = objectMapper.createObjectNode();
    content.put("text", request.content() == null ? "" : request.content());
    body.put("content", objectMapper.writeValueAsString(content));
    return body;
  }

  /**
   * 读取配置。
   *
   * @return 返回值
   */
  private PersonaProperties.FeishuConfig config() {
    return properties.getFeishu();
  }

  private String receiveIdType() {
    String value = config().getReceiveIdType();
    return StringUtils.hasText(value) ? value.trim() : "open_id";
  }

  private OkHttpClient client() {
    return new OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(Duration.ofMillis(timeoutMs()).toMillis(), TimeUnit.MILLISECONDS)
        .readTimeout(Duration.ofMillis(timeoutMs()).toMillis(), TimeUnit.MILLISECONDS)
        .writeTimeout(
            Duration.ofMillis(Math.min(timeoutMs(), 15000)).toMillis(), TimeUnit.MILLISECONDS)
        .build();
  }

  private int timeoutMs() {
    Integer timeout = config().getSendTimeoutMs();
    return timeout == null || timeout <= 0 ? 5000 : timeout;
  }

  private boolean retryable(int statusCode) {
    return statusCode == 429 || statusCode >= 500;
  }

  /**
   * 裁剪字符串（TrailingSlash）。
   *
   * @param value 参数
   * @return 返回值
   */
  private String trimTrailingSlash(String value) {
    return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
  }

  /**
   * 构造飞书通道发送失败异常。
   *
   * @param request 出站请求
   * @param statusCode HTTP 状态码
   * @return 通道异常
   */
  private MessageChannelException failure(
      OutboundMessageRequest request,
      int statusCode,
      boolean retryable,
      String message,
      Throwable cause) {
    return new MessageChannelException(
        CHANNEL, request.requestId(), statusCode, retryable, message, cause);
  }
}
