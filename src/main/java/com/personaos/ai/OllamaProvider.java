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
 * 本地 Ollama 对话提供方。
 *
 * <p>通过 Ollama HTTP API（{@code /api/chat}）调用本机或局域网模型，不走公有云。 支持 {@link AiCapability#CHAT} 与 {@link
 * AiCapability#EMBEDDING} 能力声明，实际对话走 chat 接口。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OllamaProvider implements AiProvider {

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private final PersonaProperties personaProperties;
  private final ObjectMapper objectMapper;
  private final com.personaos.security.OutboundHttp network;

  /**
   * 返回提供方名称。
   *
   * @return 提供方标识
   */
  @Override
  public String providerName() {
    return "ollama";
  }

  /**
   * 返回该提供方在路由器中的路由名。
   *
   * @return 路由常量
   */
  @Override
  public String routeName() {
    return AiRouterService.ROUTE_OLLAMA_LOCAL;
  }

  /**
   * 返回当前配置使用的模型名。
   *
   * @return 模型标识
   */
  @Override
  public String model() {
    return config().getChatModel();
  }

  /**
   * 是否为云端提供方。
   *
   * @return 云端为 {@code true}，本地为 {@code false}
   */
  @Override
  public boolean cloud() {
    return false;
  }

  /**
   * 返回该提供方支持的能力集合。
   *
   * @return 能力枚举集合
   */
  @Override
  public Set<AiCapability> capabilities() {
    return Set.of(AiCapability.CHAT, AiCapability.EMBEDDING);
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
    return AiProvider.super.supports(request)
        && config().isEnabled()
        && StringUtils.hasText(config().getBaseUrl())
        && StringUtils.hasText(config().getChatModel());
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
    var config = config();
    try {
      ObjectNode body = objectMapper.createObjectNode();
      body.put("model", config.getChatModel());
      body.put("stream", false);

      ArrayNode messages = objectMapper.createArrayNode();
      if (StringUtils.hasText(request.systemPrompt())) {
        messages.add(message("system", request.systemPrompt()));
      }
      messages.add(message("user", request.userMessage()));
      body.set("messages", messages);

      OkHttpClient client =
          network
              .harden(
                  new OkHttpClient.Builder()
                      .connectTimeout(
                          Duration.ofSeconds(Math.max(1, config.getTimeoutSeconds())).toMillis(),
                          TimeUnit.MILLISECONDS)
                      .readTimeout(
                          Duration.ofSeconds(Math.max(1, config.getTimeoutSeconds())).toMillis(),
                          TimeUnit.MILLISECONDS)
                      .callTimeout(120, TimeUnit.SECONDS))
              .build();
      Request httpRequest =
          new Request.Builder()
              .url(trimTrailingSlash(config.getBaseUrl()) + "/api/chat")
              .post(RequestBody.create(objectMapper.writeValueAsString(body), JSON))
              .build();

      try (Response response = client.newCall(httpRequest).execute()) {
        String responseBody = response.body() == null ? "" : response.body().string();
        if (!response.isSuccessful()) {
          throw new IllegalStateException(
              "Ollama returned status " + response.code() + ": " + responseBody);
        }
        JsonNode root = objectMapper.readTree(responseBody);
        return root.path("message").path("content").asText("").trim();
      }
    } catch (Exception e) {
      log.warn("[Ollama] chat failed model={} reason={}", config.getChatModel(), e.getMessage());
      throw new RuntimeException("Ollama chat failed", e);
    }
  }

  /**
   * 构造 Ollama 消息节点。
   *
   * @param role 角色，如 system/user
   * @param content 文本内容
   * @return JSON 对象节点
   */
  private ObjectNode message(String role, String content) {
    ObjectNode node = objectMapper.createObjectNode();
    node.put("role", role);
    node.put("content", content);
    return node;
  }

  /**
   * 读取 Ollama 配置。
   *
   * @return 配置对象
   */
  private PersonaProperties.AiConfig.OllamaConfig config() {
    return personaProperties.getAi().getOllama();
  }

  /**
   * 去掉 baseUrl 末尾斜杠，避免拼接路径出现双斜杠。
   *
   * @param value 原始 URL
   * @return 规范化后的 URL
   */
  private String trimTrailingSlash(String value) {
    return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
  }
}
