package com.personaos.ai;

/** 单次供应方响应；null 用量表示未测量，不等价于零费用或零 token。 */
public record AiCompletion(String text, Long inputTokens, Long outputTokens) {
  public static AiCompletion fromUsage(String text, com.fasterxml.jackson.databind.JsonNode usage) {
    return new AiCompletion(
        text,
        nonNegative(usage.path("prompt_tokens")),
        nonNegative(usage.path("completion_tokens")));
  }

  private static Long nonNegative(com.fasterxml.jackson.databind.JsonNode value) {
    return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() >= 0
        ? value.asLong()
        : null;
  }
}
