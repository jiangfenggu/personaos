package com.personaos.orchestration.runner;

import com.personaos.orchestration.*;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 人工检查中间结果的门；批准此门不授予下一节点的外部写权限。 */
@Component
@RequiredArgsConstructor
public class ApprovalGateStepRunner implements StepRunner {
  private final PlanV2Store store;

  public String stepType() {
    return TaskPlanStep.TYPE_APPROVAL_GATE;
  }

  public StepResult run(StepRunContext context) {
    if (context.runContext() == null)
      return StepResult.failed("approval gate requires claimed context");
    var row =
        store.gate(context.runContext(), context.step().getPlanId(), context.step().getStepKey());
    return switch (String.valueOf(row.get("status"))) {
      case "APPROVED" -> StepResult.done(Map.of("approved", true));
      case "REJECTED" -> StepResult.failed("approval gate rejected");
      default -> StepResult.suspend("gate:" + row.get("id"), "等待人工检查中间结果");
    };
  }
}
