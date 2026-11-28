package com.personaos.orchestration.runner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.mcp.*;
import com.personaos.orchestration.*;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 工具节点从不绕过 MCP 安全链；节点业务键固定，重跑复用原审批而不是再次外发。 */
@Component
@RequiredArgsConstructor
public class ToolCallStepRunner implements StepRunner {
  private final McpToolService tools;
  private final PendingToolCallMapper pending;
  private final ObjectMapper json;
  private final PlanV2Store plans;

  public String stepType() {
    return TaskPlanStep.TYPE_TOOL_CALL;
  }

  public StepResult run(StepRunContext context) throws Exception {
    if (context.runContext() == null)
      return StepResult.failed("tool runner requires claimed context");
    plans.assertAttempt(context);
    var result =
        tools.callToolClaimed(
            String.valueOf(context.input().get("toolName")),
            json.writeValueAsString(context.input().get("arguments")),
            context.taskId(),
            "plan-step:" + context.step().getId(),
            "plan:" + context.step().getPlanId() + ":" + context.step().getStepKey(),
            context.runContext(),
            context.step().getId(),
            context.attemptToken());
    if (result.pendingId() != null) {
      var call = pending.selectById(result.pendingId());
      if (call != null && "EXECUTED".equals(call.getStatus()))
        return StepResult.done(
            Map.of("text", call.getResultContent() == null ? "" : call.getResultContent()));
      if (call != null && java.util.Set.of("FAILED", "REJECTED").contains(call.getStatus()))
        return StepResult.failed("tool approval " + call.getStatus());
      return StepResult.suspend("mcp:" + result.pendingId(), "工具调用等待批准或结果核对");
    }
    return result.success()
        ? StepResult.done(Map.of("text", result.content() == null ? "" : result.content()))
        : StepResult.failed(result.error());
  }
}
