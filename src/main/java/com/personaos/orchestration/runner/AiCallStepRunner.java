package com.personaos.orchestration.runner;

import com.personaos.ai.AiChatResult;
import com.personaos.ai.AiRouterService;
import com.personaos.orchestration.StepRunner;
import com.personaos.orchestration.TaskPlanStep;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * AI_CALL 步骤执行器：经 AiRouterService 生成文本。
 *
 * <p>输入约定：{@code systemPrompt}（模板给定）、{@code route}（可选路由提示）。v2 由编排器把
 * inputRefs 解析成 {@code userMessage}；v1 兼容输入按 {@code prev.summary}、{@code prev.text} 取值。
 * 缺少文本返回结构化失败。编排步骤使用中立提示词；社交人格不进入研究或执行任务。
 */
@Component
@RequiredArgsConstructor
public class AiCallStepRunner implements StepRunner {

  private final AiRouterService aiRouterService;

  @Override
  public String stepType() {
    return TaskPlanStep.TYPE_AI_CALL;
  }

  @Override
  public StepResult run(StepRunContext context) {
    String systemPrompt = String.valueOf(context.input().getOrDefault("systemPrompt", ""));
    String route = stringOrNull(context.input().get("route"));
    String userMessage = resolveUserMessage(context.input());
    if (userMessage.isBlank()) {
      return StepResult.failed(
          "AI_CALL step has no user message (no prev output, no input.userMessage)");
    }
    AiChatResult result = aiRouterService.chat(route, systemPrompt, userMessage);
    if (!result.success()) {
      // 结构化失败：交给 PlanExecutor 按步骤级 max_retries 重试，不把兜底文案当输出。
      return StepResult.failed("AI unavailable: " + result.reply());
    }
    Map<String, Object> output = new java.util.LinkedHashMap<>();
    output.put("text", result.reply());
    output.put("route", result.route());
    if (result.inputTokens() != null && result.outputTokens() != null)
      output.put("tokenUsed", Math.addExact(result.inputTokens(), result.outputTokens()));
    if (result.inputTokens() != null) output.put("inputTokens", result.inputTokens());
    if (result.outputTokens() != null) output.put("outputTokens", result.outputTokens());
    return StepResult.done(output);
  }

  /** 用户消息优先级：显式 input.userMessage > prev.summary > prev.text。 */
  private String resolveUserMessage(Map<String, Object> input) {
    String explicit = stringOrNull(input.get("userMessage"));
    if (explicit != null && !explicit.isBlank()) {
      return explicit;
    }
    Object prev = input.get("prev");
    if (prev instanceof Map<?, ?> prevMap) {
      Object summary = prevMap.get("summary");
      if (summary != null && !String.valueOf(summary).isBlank()) {
        return String.valueOf(summary);
      }
      Object text = prevMap.get("text");
      if (text != null && !String.valueOf(text).isBlank()) {
        return String.valueOf(text);
      }
    }
    return "";
  }

  private String stringOrNull(Object value) {
    return value == null ? null : String.valueOf(value);
  }
}
