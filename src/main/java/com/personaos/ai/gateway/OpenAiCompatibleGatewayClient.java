package com.personaos.ai.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.ai.AiRequest;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** OpenAI-compatible 中转调用客户端。 */
@Service
@RequiredArgsConstructor
public class OpenAiCompatibleGatewayClient {

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private final ObjectMapper objectMapper;
  private final com.personaos.security.OutboundHttp network;

  /**
   * 调用 OpenAI-compatible chat completions。
   *
   * @param baseUrl 中转基础地址
   * @param apiKey 明文 API Key
   * @param model 模型名称
   * @param request AI 请求
   * @param timeoutMs 超时时间，单位毫秒
   * @return 模型回复
   */
  public String chat(
      String baseUrl, String apiKey, String model, AiRequest request, int timeoutMs) {
    return complete(baseUrl, apiKey, model, request, timeoutMs).text();
  }

  /** 使用响应中的 usage 原值，不用字符数估算冒充账单用量。 */
  public com.personaos.ai.AiCompletion complete(
      String baseUrl, String apiKey, String model, AiRequest request, int timeoutMs) {
    if (!StringUtils.hasText(baseUrl)) {
      throw new IllegalArgumentException("中转 baseUrl 不能为空");
    }
    if (!StringUtils.hasText(apiKey)) {
      throw new IllegalArgumentException("中转 apiKey 不能为空");
    }
    if (!StringUtils.hasText(model)) {
      throw new IllegalArgumentException("中转 model 不能为空");
    }
    try {
      OkHttpClient client =
          network
              .harden(
                  new OkHttpClient.Builder()
                      .connectTimeout(
                          Duration.ofMillis(safeTimeout(timeoutMs)).toMillis(),
                          TimeUnit.MILLISECONDS)
                      .readTimeout(
                          Duration.ofMillis(safeTimeout(timeoutMs)).toMillis(),
                          TimeUnit.MILLISECONDS)
                      .writeTimeout(
                          Duration.ofMillis(Math.min(safeTimeout(timeoutMs), 15000)).toMillis(),
                          TimeUnit.MILLISECONDS)
                      .callTimeout(safeTimeout(timeoutMs), TimeUnit.MILLISECONDS))
              .build();

      ObjectNode body = objectMapper.createObjectNode();
      body.put("model", model);
      body.put("stream", false);
      ArrayNode messages = objectMapper.createArrayNode();
      if (StringUtils.hasText(request.systemPrompt())) {
        messages.add(message("system", request.systemPrompt()));
      }
      messages.add(message("user", request.userMessage()));
      body.set("messages", messages);

      Request httpRequest =
          new Request.Builder()
              .url(trimTrailingSlash(baseUrl) + "/chat/completions")
              .addHeader("Authorization", "Bearer " + apiKey)
              .addHeader("Content-Type", "application/json")
              .post(RequestBody.create(objectMapper.writeValueAsString(body), JSON))
              .build();

      try (Response response = client.newCall(httpRequest).execute()) {
        String responseBody = response.body() == null ? "" : response.body().string();
        if (!response.isSuccessful()) {
          throw new IllegalStateException("gateway returned status " + response.code());
        }
        JsonNode root = objectMapper.readTree(responseBody);
        JsonNode content = root.path("choices").path(0).path("message").path("content");
        if (content.isMissingNode() || !StringUtils.hasText(content.asText())) {
          throw new IllegalStateException("gateway returned unexpected response format");
        }
        return com.personaos.ai.AiCompletion.fromUsage(content.asText().trim(), root.path("usage"));
      }
    } catch (Exception e) {
      throw new RuntimeException("OpenAI-compatible gateway chat failed", e);
    }
  }

  /**
   * 消息相关。
   *
   * @param role 参数
   * @param content 参数
   * @return 返回值
   */
  private ObjectNode message(String role, String content) {
    ObjectNode node = objectMapper.createObjectNode();
    node.put("role", role);
    node.put("content", content);
    return node;
  }

  private int safeTimeout(int timeoutMs) {
    return Math.max(1000, Math.min(timeoutMs, 120000));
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
}
