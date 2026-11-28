package com.personaos.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.config.PersonaProperties;
import java.io.IOException;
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
 * Anthropic Claude 云端对话提供方。
 *
 * <p>调用 Messages API，将统一 {@link AiRequest} 转换为 Claude 请求体。需要配置有效的 API Key 才会在 {@link
 * #supports(AiRequest)} 中返回可用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClaudeService implements AiProvider {

  private static final String API_URL = "https://api.anthropic.com/v1/messages";
  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private final PersonaProperties personaProperties;
  private final ObjectMapper objectMapper;
  private final OkHttpClient httpClient =
      new OkHttpClient.Builder()
          .connectTimeout(15, TimeUnit.SECONDS)
          .readTimeout(60, TimeUnit.SECONDS)
          .writeTimeout(15, TimeUnit.SECONDS)
          .build();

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
    return "claude";
  }

  /**
   * 返回该提供方在路由器中的路由名。
   *
   * @return 路由常量
   */
  @Override
  public String routeName() {
    return AiRouterService.ROUTE_CLAUDE_DIRECT;
  }

  /**
   * 返回当前配置使用的模型名。
   *
   * @return 模型标识
   */
  @Override
  public String model() {
    return personaProperties.getAi().getClaude().getModel();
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
    var claudeConfig = personaProperties.getAi().getClaude();
    return AiProvider.super.supports(request) && StringUtils.hasText(claudeConfig.getApiKey());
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
    var claudeConfig = personaProperties.getAi().getClaude();

    try {
      ObjectNode requestBody = objectMapper.createObjectNode();
      requestBody.put("model", claudeConfig.getModel());
      requestBody.put("max_tokens", claudeConfig.getMaxTokens());

      if (StringUtils.hasText(request.systemPrompt())) {
        requestBody.put("system", request.systemPrompt());
      }

      ArrayNode messages = objectMapper.createArrayNode();
      ObjectNode userMsg = objectMapper.createObjectNode();
      userMsg.put("role", "user");
      userMsg.put("content", request.userMessage());
      messages.add(userMsg);
      requestBody.set("messages", messages);

      Request httpRequest =
          new Request.Builder()
              .url(API_URL)
              .addHeader("x-api-key", claudeConfig.getApiKey())
              .addHeader("anthropic-version", "2023-06-01")
              .addHeader("content-type", "application/json")
              .post(RequestBody.create(objectMapper.writeValueAsString(requestBody), JSON))
              .build();

      log.info(
          "[Claude] requesting model={} inputLength={}",
          claudeConfig.getModel(),
          request.userMessage().length());

      try (Response response = httpClient.newCall(httpRequest).execute()) {
        if (!response.isSuccessful()) {
          String errorBody =
              response.body() != null ? response.body().string() : "empty response body";
          log.error("[Claude] API error status={}", response.code());
          throw new IllegalStateException("Claude returned status " + response.code());
        }

        return parseReply(response.body().string());
      }
    } catch (IOException e) {
      log.error("[Claude] network error: {}", e.getMessage());
      throw new RuntimeException("Claude communication failed", e);
    }
  }

  /**
   * 解析 Claude Messages API 响应中的首段文本。
   *
   * @param responseJson 原始响应 JSON
   * @return 回复文本
   * @throws IOException JSON 解析失败
   * @throws RuntimeException 响应结构不符合预期
   */
  private String parseReply(String responseJson) throws IOException {
    JsonNode root = objectMapper.readTree(responseJson);
    JsonNode contentArray = root.get("content");

    if (contentArray != null && contentArray.isArray() && !contentArray.isEmpty()) {
      String reply = contentArray.get(0).get("text").asText();
      log.debug("[Claude] reply received length={}", reply.length());
      return reply.trim();
    }

    throw new RuntimeException("Claude API returned unexpected response format");
  }
}
