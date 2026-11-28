package com.personaos.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.channel.MessageChannel;
import com.personaos.channel.MessageChannelException;
import com.personaos.channel.OutboundMessageRequest;
import com.personaos.channel.OutboundMessageResult;
import com.personaos.config.PersonaProperties;
import java.time.Duration;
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
 * Telegram 消息通道。
 *
 * <p>通过 Telegram Bot API 的 {@code sendMessage} 发送文本消息。适配器只处理外发， 不处理 webhook 入站；入站 Telegram
 * 消息后续仍应转换为统一 {@code IncomingMessage} 再进入安全层。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TelegramMessageChannel implements MessageChannel {

  /** Telegram 通道名。 */
  public static final String CHANNEL = "TELEGRAM";

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private final PersonaProperties properties;
  private final ObjectMapper objectMapper;

  /**
   * 返回统一通道名。
   *
   * @return `TELEGRAM`
   */
  @Override
  public String channel() {
    return CHANNEL;
  }

  /**
   * 发送 Telegram 文本消息。
   *
   * <p>请求中的 {@code toId} 对应 Telegram Bot API 的 {@code chat_id}。 当配置不完整、平台返回非 2xx 或响应 {@code
   * ok=false} 时抛出统一通道异常。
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
      throw failure(normalized, 0, false, "telegram chat_id 不能为空", null);
    }
    try {
      Request httpRequest =
          new Request.Builder()
              .url(
                  trimTrailingSlash(config().getBaseUrl())
                      + "/bot"
                      + config().getBotToken()
                      + "/sendMessage")
              .post(RequestBody.create(objectMapper.writeValueAsString(body(normalized)), JSON))
              .build();
      try (Response response = client().newCall(httpRequest).execute()) {
        String responseBody = response.body() == null ? "" : response.body().string();
        if (!response.isSuccessful()) {
          throw failure(
              normalized,
              response.code(),
              retryable(response.code()),
              "telegram returned status " + response.code() + ": " + responseBody,
              null);
        }
        JsonNode root = objectMapper.readTree(responseBody);
        if (!root.path("ok").asBoolean(false)) {
          String description = root.path("description").asText("telegram returned ok=false");
          throw failure(normalized, response.code(), false, description, null);
        }
        log.info(
            "[telegram] send ok requestId={} chatId={}", normalized.requestId(), normalized.toId());
        return new OutboundMessageResult(
            CHANNEL, true, response.code(), normalized.requestId(), "ok", 1);
      }
    } catch (MessageChannelException e) {
      throw e;
    } catch (Exception e) {
      throw failure(normalized, 0, true, "telegram transport result unavailable", null);
    }
  }

  /**
   * 判断是否启用。
   *
   * @return 返回值
   */
  private boolean enabled() {
    PersonaProperties.TelegramConfig config = properties.getTelegram();
    return config.isEnabled() && StringUtils.hasText(config.getBotToken());
  }

  /**
   * 返回禁用态响应（Reason）。
   *
   * @return 返回值
   */
  private String disabledReason() {
    return "telegram channel is not configured, set personaos.telegram.enabled=true and bot-token";
  }

  private ObjectNode body(OutboundMessageRequest request) {
    ObjectNode node = objectMapper.createObjectNode();
    node.put("chat_id", request.toId());
    node.put("text", request.content() == null ? "" : request.content());
    return node;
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

  /**
   * 读取配置。
   *
   * @return 返回值
   */
  private PersonaProperties.TelegramConfig config() {
    return properties.getTelegram();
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
   * 构造 Telegram 通道发送失败异常。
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
