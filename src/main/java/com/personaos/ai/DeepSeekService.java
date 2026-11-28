package com.personaos.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.config.PersonaProperties;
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
 * DeepSeek 云端对话提供方。
 *
 * <p>兼容 OpenAI Chat Completions 风格接口。若 API Key 为占位符或未配置， 则视为不可用，避免误调用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeepSeekService implements AiProvider {

  private static final String PLACEHOLDER_API_KEY = "你的DEEPSEEK_API_KEY";

  private final PersonaProperties personaProperties;
  private final ObjectMapper objectMapper;
  private final com.personaos.security.OutboundHttp network;

  private OkHttpClient httpClient() {
    return network
        .harden(
            new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(90, TimeUnit.SECONDS))
        .build();
  }

  /**
   * 便捷对话入口，内部转为默认云端 {@link AiRequest} 后调用。
   *
   * @param systemPrompt 系统提示词
   * @param userMessage 用户消息
   * @return 模型回复
   */
  public String chat(String systemPrompt, String userMessage) {
    return chat(AiRequest.cloudChat(systemPrompt, userMessage));
  }

  /**
   * 返回提供方名称。
   *
   * @return 提供方标识
   */
  @Override
  public String providerName() {
    return "deepseek";
  }

  /**
   * 返回该提供方在路由器中的路由名。
   *
   * @return 路由常量
   */
  @Override
  public String routeName() {
    return AiRouterService.ROUTE_DEEPSEEK_DEFAULT;
  }

  /**
   * 返回当前配置使用的模型名。
   *
   * @return 模型标识
   */
  @Override
  public String model() {
    return personaProperties.getAi().getDeepseek().getModel();
  }

  /**
   * 是否为云端提供方。
   *
   * @return 云端为 {@code true}，本地为 {@code false}
   */
  @Override
  public boolean cloud() {
    return true;
  }

  /**
   * 返回该提供方支持的能力集合。
   *
   * @return 能力枚举集合
   */
  @Override
  public Set<AiCapability> capabilities() {
    return Set.of(AiCapability.CHAT);
  }

  /**
   * 判断是否可以处理给定请求。
   *
   * <p>除接口默认条件外，还会检查本提供方的启用状态与必要配置（如 API Key、模型名）。
   *
   * @param request AI 请求
   * @return 可处理返回 {@code true}
   */
  @Override
  public boolean supports(AiRequest request) {
    var config = personaProperties.getAi().getDeepseek();
    return AiProvider.super.supports(request)
        && config != null
        && StringUtils.hasText(config.getApiKey())
        && !PLACEHOLDER_API_KEY.equals(config.getApiKey());
  }

  /**
   * 执行对话补全并返回模型回复文本。
   *
   * @param request 统一 AI 请求
   * @return 模型回复
   * @throws RuntimeException 网络或 API 失败时抛出
   */
  @Override
  public String chat(AiRequest request) {
    return complete(request).text();
  }

  @Override
  public AiCompletion complete(AiRequest request) {
    var config = personaProperties.getAi().getDeepseek();

    if (config == null
        || !StringUtils.hasText(config.getApiKey())
        || PLACEHOLDER_API_KEY.equals(config.getApiKey())) {
      throw new IllegalStateException("DeepSeek API Key 未配置");
    }

    try {
      ObjectNode requestBody = objectMapper.createObjectNode();
      requestBody.put("model", config.getModel());
      requestBody.put("max_tokens", config.getMaxTokens());
      requestBody.put("temperature", config.getTemperature());
      requestBody.put("stream", false);

      ArrayNode messages = objectMapper.createArrayNode();
      if (StringUtils.hasText(request.systemPrompt())) {
        messages.add(
            objectMapper
                .createObjectNode()
                .put("role", "system")
                .put("content", request.systemPrompt()));
      }
      messages.add(
          objectMapper
              .createObjectNode()
              .put("role", "user")
              .put("content", request.userMessage()));
      requestBody.set("messages", messages);

      Request httpRequest =
          new Request.Builder()
              .url(config.getBaseUrl() + "/chat/completions")
              .addHeader("Authorization", "Bearer " + config.getApiKey())
              .addHeader("Content-Type", "application/json")
              .post(
                  RequestBody.create(
                      objectMapper.writeValueAsString(requestBody),
                      MediaType.get("application/json; charset=utf-8")))
              .build();

      log.info("[DeepSeek] requesting model={}", config.getModel());

      try (Response response = httpClient().newCall(httpRequest).execute()) {
        String responseBody = response.body() != null ? response.body().string() : "";

        if (!response.isSuccessful()) {
          log.error("[DeepSeek] API error status={}", response.code());
          throw new IllegalStateException("DeepSeek returned status " + response.code());
        }

        JsonNode root = objectMapper.readTree(responseBody);
        String reply = root.path("choices").path(0).path("message").path("content").asText();
        if (!StringUtils.hasText(reply)) {
          throw new IllegalStateException("DeepSeek returned unexpected response format");
        }
        return AiCompletion.fromUsage(reply.trim(), root.path("usage"));
      }
    } catch (Exception e) {
      log.error("[DeepSeek] communication error", e);
      throw new RuntimeException("DeepSeek chat failed", e);
    }
  }
}
