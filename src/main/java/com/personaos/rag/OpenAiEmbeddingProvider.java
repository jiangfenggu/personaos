package com.personaos.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import org.springframework.util.StringUtils;

/**
 * OpenAI-compatible 语义嵌入器。
 *
 * <p>该实现调用 {@code /embeddings} 接口，默认模型为 {@code text-embedding-3-small}。 为了不改变现有 {@code
 * db/optional/rag_pgvector.sql} 中的 {@code vector(768)} 表结构， 请求体会携带 {@code
 * dimensions=personaos.rag.embedding.dimension}。如果用户换成不支持 {@code dimensions}
 * 的兼容网关或模型，应同步把配置维度、模型和数据库向量维度调整一致。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OpenAiEmbeddingProvider implements EmbeddingProvider {

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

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
    return "openai";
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
    RagProperties.Embedding cfg = ragProperties.getEmbedding();
    if (!StringUtils.hasText(cfg.getOpenaiApiKey())) {
      throw new IllegalStateException("RAG OpenAI embedding API Key 未配置");
    }

    try {
      ObjectNode body = objectMapper.createObjectNode();
      body.put("model", cfg.getOpenaiModel());
      body.put("input", text == null ? "" : text);
      body.put("dimensions", dimension());

      OkHttpClient client =
          network
              .harden(
                  new OkHttpClient.Builder()
                      .connectTimeout(
                          Math.max(1000, cfg.getOpenaiTimeoutMs()), TimeUnit.MILLISECONDS)
                      .readTimeout(Math.max(1000, cfg.getOpenaiTimeoutMs()), TimeUnit.MILLISECONDS)
                      .callTimeout(120, TimeUnit.SECONDS))
              .build();
      Request request =
          new Request.Builder()
              .url(trimTrailingSlash(cfg.getOpenaiBaseUrl()) + "/embeddings")
              .header("Authorization", "Bearer " + cfg.getOpenaiApiKey())
              .post(RequestBody.create(objectMapper.writeValueAsString(body), JSON))
              .build();

      try (Response response = client.newCall(request).execute()) {
        String responseBody = response.body() == null ? "" : response.body().string();
        if (!response.isSuccessful()) {
          throw new IllegalStateException(
              "OpenAI embeddings status " + response.code() + ": " + responseBody);
        }
        float[] vector = parseVector(responseBody);
        if (vector.length != dimension()) {
          throw new IllegalStateException(
              "OpenAI embedding dimension mismatch: expected "
                  + dimension()
                  + ", actual "
                  + vector.length);
        }
        return vector;
      }
    } catch (Exception e) {
      log.warn("[openai-embed] failed model={} reason={}", cfg.getOpenaiModel(), e.getMessage());
      throw new RuntimeException("OpenAI embedding failed", e);
    }
  }

  /**
   * 从 OpenAI-compatible 响应中读取第一条 embedding。
   *
   * @param responseJson 原始 JSON 响应
   * @return embedding 向量
   */
  private float[] parseVector(String responseJson) throws Exception {
    JsonNode embedding = objectMapper.readTree(responseJson).path("data").path(0).path("embedding");
    if (!embedding.isArray() || embedding.isEmpty()) {
      throw new IllegalStateException("OpenAI embeddings returned empty vector");
    }
    float[] vector = new float[embedding.size()];
    for (int i = 0; i < embedding.size(); i++) {
      vector[i] = (float) embedding.get(i).asDouble();
    }
    return vector;
  }

  /**
   * 裁剪字符串（TrailingSlash）。
   *
   * @param value 参数
   * @return 返回值
   */
  private String trimTrailingSlash(String value) {
    String safe = StringUtils.hasText(value) ? value.trim() : "https://api.openai.com/v1";
    return safe.endsWith("/") ? safe.substring(0, safe.length() - 1) : safe;
  }
}
