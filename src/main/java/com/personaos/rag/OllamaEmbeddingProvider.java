package com.personaos.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.config.PersonaProperties;
import com.personaos.config.RagProperties;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Component;

/**
 * 本地 Ollama 语义嵌入器。
 *
 * <p>调用 Ollama {@code /api/embeddings}（默认模型 {@code nomic-embed-text}，768 维）。 复用 {@link
 * PersonaProperties.AiConfig.OllamaConfig} 的 baseUrl / embeddingModel / timeout。 需要本地 Ollama 运行且已
 * pull 对应模型。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OllamaEmbeddingProvider implements EmbeddingProvider {

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private final PersonaProperties personaProperties;
  private final RagProperties ragProperties;
  private final ObjectMapper objectMapper;
  private final com.personaos.security.OutboundHttp network;

  /**
   * 返回提供方名称。
   *
   * @return 名称
   */
  @Override
  public String name() {
    return "ollama";
  }

  /**
   * 返回向量维度。
   *
   * @return 维度
   */
  @Override
  public int dimension() {
    return Math.max(1, ragProperties.getEmbedding().getDimension());
  }

  /**
   * 将文本编码为浮点向量。
   *
   * @param text 输入文本
   * @return 向量
   */
  @Override
  public float[] embed(String text) {
    PersonaProperties.AiConfig.OllamaConfig config = personaProperties.getAi().getOllama();
    try {
      ObjectNode body = objectMapper.createObjectNode();
      body.put("model", config.getEmbeddingModel());
      body.put("prompt", text == null ? "" : text);

      long timeoutMs = Math.max(1, config.getTimeoutSeconds()) * 1000L;
      OkHttpClient client =
          network
              .harden(
                  new OkHttpClient.Builder()
                      .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                      .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                      .callTimeout(120, TimeUnit.SECONDS))
              .build();
      Request request =
          new Request.Builder()
              .url(trimTrailingSlash(config.getBaseUrl()) + "/api/embeddings")
              .post(RequestBody.create(objectMapper.writeValueAsString(body), JSON))
              .build();

      try (Response response = client.newCall(request).execute()) {
        String responseBody = response.body() == null ? "" : response.body().string();
        if (!response.isSuccessful()) {
          throw new IllegalStateException(
              "Ollama embeddings status " + response.code() + ": " + responseBody);
        }
        JsonNode embedding = objectMapper.readTree(responseBody).path("embedding");
        if (!embedding.isArray() || embedding.isEmpty()) {
          throw new IllegalStateException("Ollama embeddings returned empty vector");
        }
        float[] vector = new float[embedding.size()];
        for (int i = 0; i < embedding.size(); i++) {
          vector[i] = (float) embedding.get(i).asDouble();
        }
        return vector;
      }
    } catch (Exception e) {
      log.warn(
          "[ollama-embed] failed model={} reason={}", config.getEmbeddingModel(), e.getMessage());
      throw new RuntimeException("Ollama embedding failed", e);
    }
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
