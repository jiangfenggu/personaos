package com.personaos.memory.longterm.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.config.PersonaProperties;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * 可选的外部专业人格分析客户端。
 *
 * <p>不同人格分析网站的 API 格式差异很大，因此这里先实现为一个通用 JSON 网关： PersonaOS 发送联系人文本与元数据，外部服务返回任意 JSON 画像结果。默认关闭，
 * 只有配置了 {@code personaos.profile-analysis.enabled=true} 和 endpoint 才会调用。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProfessionalPersonalityClient {

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private final PersonaProperties personaProperties;
  private final ObjectMapper objectMapper;
  private final SensitiveMemoryFilter sensitiveMemoryFilter;
  private final com.personaos.security.OutboundHttp network;

  /**
   * 调用专业人格/画像分析接口，返回结构化分析结果。
   *
   * @param subjectId 主体 ID
   * @param displayName 显示名
   * @param facts 事实列表
   * @return 分析结果 Map
   */
  public Map<String, Object> analyze(
      String subjectId, String displayName, List<String> facts, String latestMessage) {
    PersonaProperties.ProfileAnalysisConfig config = personaProperties.getProfileAnalysis();
    if (config == null || !config.isEnabled() || !StringUtils.hasText(config.getEndpoint())) {
      return Map.of();
    }

    String text = buildAnalysisText(facts, latestMessage);
    int minLength = config.getMinTextLength() == null ? 600 : config.getMinTextLength();
    if (text.length() < minLength) {
      return Map.of();
    }

    try {
      ObjectNode payload = objectMapper.createObjectNode();
      payload.put("provider", safe(config.getProvider()));
      payload.put("subjectId", safe(subjectId));
      payload.put("displayName", safe(displayName));
      payload.put("language", "zh-CN");
      payload.put("text", sensitiveMemoryFilter.redact(text));
      ArrayNode factNodes = objectMapper.createArrayNode();
      if (facts != null) {
        facts.stream()
            .filter(StringUtils::hasText)
            .map(sensitiveMemoryFilter::redact)
            .forEach(factNodes::add);
      }
      payload.set("facts", factNodes);

      OkHttpClient client =
          network
              .harden(
                  new OkHttpClient.Builder()
                      .connectTimeout(timeout(config), TimeUnit.MILLISECONDS)
                      .readTimeout(timeout(config), TimeUnit.MILLISECONDS)
                      .writeTimeout(timeout(config), TimeUnit.MILLISECONDS)
                      .callTimeout(timeout(config), TimeUnit.MILLISECONDS))
              .build();

      Request.Builder requestBuilder =
          new Request.Builder()
              .url(config.getEndpoint())
              .addHeader("Content-Type", "application/json")
              .post(RequestBody.create(objectMapper.writeValueAsString(payload), JSON));
      if (StringUtils.hasText(config.getApiKey())) {
        requestBuilder.addHeader("Authorization", "Bearer " + config.getApiKey());
      }

      try (Response response = client.newCall(requestBuilder.build()).execute()) {
        String body = response.body() == null ? "" : response.body().string();
        if (!response.isSuccessful() || !StringUtils.hasText(body)) {
          log.warn(
              "[profile-analysis] external analysis skipped | provider={} status={}",
              config.getProvider(),
              response.code());
          return Map.of();
        }
        Map<String, Object> parsed = objectMapper.readValue(body, new TypeReference<>() {});
        return normalizeExternalResult(config.getProvider(), parsed);
      }
    } catch (Exception e) {
      log.warn(
          "[profile-analysis] external analysis failed | provider={} reason={}",
          config.getProvider(),
          e.getMessage());
      return Map.of();
    }
  }

  /**
   * 规范化输入值（ExternalResult）。
   *
   * @param provider 参数
   * @param parsed 参数
   * @return 返回值
   */
  private Map<String, Object> normalizeExternalResult(String provider, Map<String, Object> parsed) {
    if (parsed == null || parsed.isEmpty()) {
      return Map.of();
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("provider", StringUtils.hasText(provider) ? provider : "custom");
    result.put("raw", parsed);
    result.put("confidence", parsed.getOrDefault("confidence", "external"));
    return result;
  }

  /**
   * 构建结果对象（AnalysisText）。
   *
   * @param facts 参数
   * @param latestMessage 参数
   * @return 返回值
   */
  private String buildAnalysisText(List<String> facts, String latestMessage) {
    StringBuilder builder = new StringBuilder();
    if (facts != null) {
      facts.stream()
          .filter(StringUtils::hasText)
          .forEach(fact -> builder.append(fact).append('\n'));
    }
    if (StringUtils.hasText(latestMessage)) {
      builder.append(latestMessage);
    }
    return builder.toString().trim();
  }

  private int timeout(PersonaProperties.ProfileAnalysisConfig config) {
    int millis = config.getTimeoutMs() == null ? 3000 : config.getTimeoutMs();
    return (int) Math.max(500, Math.min(Duration.ofSeconds(15).toMillis(), millis));
  }

  private String safe(String value) {
    return value == null ? "" : value;
  }
}
