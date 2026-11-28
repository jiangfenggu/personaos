package com.personaos.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.config.PersonaProperties;
import java.time.Duration;
import java.util.Set;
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
 * Google Gemini 聊天模型 Provider。
 *
 * <p>Gemini 不使用 OpenAI-compatible 的 {@code /chat/completions} 报文， 因此这里单独适配 {@code
 * generateContent}。API Key、基础地址或模型名为空时， 该 Provider 会从路由候选中自动跳过。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GeminiProvider implements AiProvider {

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private final PersonaProperties properties;
  private final ObjectMapper objectMapper;
  private final com.personaos.security.OutboundHttp network;

  /** {@inheritDoc} */
  @Override
  public String providerName() {
    return "gemini";
  }

  /** {@inheritDoc} */
  @Override
  public String routeName() {
    return AiRouterService.ROUTE_GEMINI;
  }

  /** {@inheritDoc} */
  @Override
  public String model() {
    return properties.getAi().getGemini().getModel();
  }

  /** {@inheritDoc} */
  @Override
  public boolean cloud() {
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public Set<AiCapability> capabilities() {
    return Set.of(AiCapability.CHAT);
  }

  /**
   * 判断 Gemini 配置是否足以处理本次请求。
   *
   * <p>除接口默认的云端/能力判断外，还要求 API Key、基础地址和模型名都已配置。
   *
   * @param request AI 请求
   * @return 配置完整且请求允许云端时返回 true
   */
  @Override
  public boolean supports(AiRequest request) {
    var cfg = properties.getAi().getGemini();
    return AiProvider.super.supports(request)
        && StringUtils.hasText(cfg.getApiKey())
        && StringUtils.hasText(cfg.getBaseUrl())
        && StringUtils.hasText(cfg.getModel());
  }

  /**
   * 调用 Gemini {@code generateContent} 接口。
   *
   * @param request AI 请求
   * @return Gemini 模型回复文本
   */
  @Override
  public String chat(AiRequest request) {
    var cfg = properties.getAi().getGemini();
    try {
      OkHttpClient client =
          network
              .harden(
                  new OkHttpClient.Builder()
                      .connectTimeout(
                          Duration.ofMillis(safeTimeout(cfg.getTimeoutMs())).toMillis(),
                          TimeUnit.MILLISECONDS)
                      .readTimeout(
                          Duration.ofMillis(safeTimeout(cfg.getTimeoutMs())).toMillis(),
                          TimeUnit.MILLISECONDS)
                      .writeTimeout(
                          Duration.ofMillis(Math.min(safeTimeout(cfg.getTimeoutMs()), 15000))
                              .toMillis(),
                          TimeUnit.MILLISECONDS)
                      .callTimeout(120, TimeUnit.SECONDS))
              .build();

      Request httpRequest =
          new Request.Builder()
              .url(
                  trimTrailingSlash(cfg.getBaseUrl())
                      + "/models/"
                      + cfg.getModel()
                      + ":generateContent")
              // 密钥走请求头而非 URL query——URL 会进入 OkHttp 异常消息、访问日志与代理日志。
              .header("x-goog-api-key", cfg.getApiKey())
              .post(RequestBody.create(objectMapper.writeValueAsString(body(request)), JSON))
              .build();

      try (Response response = client.newCall(httpRequest).execute()) {
        String responseBody = response.body() == null ? "" : response.body().string();
        if (!response.isSuccessful()) {
          throw new IllegalStateException(
              "Gemini returned status " + response.code() + ": " + responseBody);
        }
        return parseReply(responseBody);
      }
    } catch (Exception e) {
      log.warn("[Gemini] chat failed model={} reason={}", cfg.getModel(), e.getMessage());
      throw new RuntimeException("Gemini chat failed", e);
    }
  }

  /**
   * 构造 Gemini 请求体。
   *
   * <p>Gemini 把系统提示放在 {@code systemInstruction}，用户消息放在 {@code contents}。
   * 这里不引入人格规则，调用方传入什么系统提示就按原样发送。
   *
   * @param request AI 请求
   * @return Gemini 请求体
   */
  private ObjectNode body(AiRequest request) {
    ObjectNode root = objectMapper.createObjectNode();
    if (StringUtils.hasText(request.systemPrompt())) {
      ObjectNode systemInstruction = objectMapper.createObjectNode();
      ArrayNode parts = objectMapper.createArrayNode();
      parts.add(objectMapper.createObjectNode().put("text", request.systemPrompt()));
      systemInstruction.set("parts", parts);
      root.set("systemInstruction", systemInstruction);
    }

    ArrayNode contents = objectMapper.createArrayNode();
    ObjectNode user = objectMapper.createObjectNode();
    user.put("role", "user");
    ArrayNode userParts = objectMapper.createArrayNode();
    userParts.add(objectMapper.createObjectNode().put("text", request.userMessage()));
    user.set("parts", userParts);
    contents.add(user);
    root.set("contents", contents);
    return root;
  }

  /**
   * 从 Gemini 响应中解析第一条文本回复。
   *
   * @param responseJson Gemini 原始响应 JSON
   * @return 模型回复文本
   * @throws Exception 响应不是预期结构时抛出
   */
  private String parseReply(String responseJson) throws Exception {
    JsonNode root = objectMapper.readTree(responseJson);
    String text =
        root.path("candidates")
            .path(0)
            .path("content")
            .path("parts")
            .path(0)
            .path("text")
            .asText("");
    if (!StringUtils.hasText(text)) {
      throw new IllegalStateException("Gemini returned unexpected response format");
    }
    return text.trim();
  }

  /**
   * 归一化超时时间。
   *
   * @param timeoutMs 配置的超时时间
   * @return 可用于 HTTP 客户端的超时时间
   */
  private int safeTimeout(Integer timeoutMs) {
    return timeoutMs == null || timeoutMs <= 0 ? 60000 : timeoutMs;
  }

  /**
   * 移除基础地址末尾的斜杠。
   *
   * @param value 基础地址
   * @return 无尾随斜杠的地址
   */
  private String trimTrailingSlash(String value) {
    return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
  }
}
