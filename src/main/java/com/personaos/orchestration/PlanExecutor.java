package com.personaos.orchestration;

import com.personaos.agent.AgentDescriptor;
import com.personaos.agent.AgentRunResult;
import com.personaos.agent.AgentWorker;
import com.personaos.agent.TaskRunContext;
import com.personaos.runtime.TaskStep;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.RiskLevel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 多步编排执行器（M1）——以 AgentWorker 形态接入现有分发，替代 LongTaskEngine 的定位。
 *
 * <p>执行循环：findOrCreate 计划 → 从第一个非终态步骤起逐个执行（claim 占位 → StepRunner 执行 → completeStep 回填输出，输出以
 * key="prev" 注入下一步输入）。恢复语义天然成立： 重跑时已 DONE 的步骤直接跳过、输出从库里读回。尚未落 DONE 的步骤可能再次执行， 外部副作用仍必须由 MCP
 * 审批和幂等契约保护。
 *
 * <p>关键不变量：步骤状态变更全部经 {@link PlanStore} 条件 UPDATE；执行外部副作用前必先 校验当前租约并占位 RUNNING，占位失败则重新调度。步骤失败按步骤级
 * max_retries 决定回 PENDING 还是判死计划——注意步骤重试靠任务级 requeue 触发下一轮 run()。
 */
@Slf4j
@Component
public class PlanExecutor implements AgentWorker {

  private static final AgentDescriptor DESCRIPTOR =
      new AgentDescriptor(
          "plan-executor",
          "orchestration",
          Set.of(TaskTypes.RESEARCH_PIPELINE),
          1,
          RiskLevel.L1_READ_PRIVATE,
          false,
          Set.of());

  private final PlanStore planStore;
  private final PlanDefinitionRegistry definitionRegistry;
  private final Map<String, StepRunner> runnersByType;
  private DagPlanEngine dagEngine;

  @org.springframework.beans.factory.annotation.Autowired
  public PlanExecutor(
      PlanStore store,
      PlanDefinitionRegistry registry,
      List<StepRunner> runners,
      DagPlanEngine engine) {
    this(store, registry, runners);
    this.dagEngine = engine;
  }

  public PlanExecutor(
      PlanStore planStore, PlanDefinitionRegistry definitionRegistry, List<StepRunner> runners) {
    this.planStore = planStore;
    this.definitionRegistry = definitionRegistry;
    this.runnersByType =
        runners.stream().collect(Collectors.toMap(StepRunner::stepType, Function.identity()));
  }

  @Override
  public AgentDescriptor descriptor() {
    return DESCRIPTOR;
  }

  @Override
  public boolean supports(TaskRunContext context) {
    return context != null
        && (TaskTypes.GOAL_EXECUTION.equals(context.taskType())
            || definitionRegistry.supports(context.taskType()));
  }

  @Override
  public AgentRunResult run(TaskRunContext context) {
    if (dagEngine != null && dagEngine.handles(context)) return dagEngine.run(context);
    PlanDefinition definition = definitionRegistry.find(context.taskType()).orElse(null);
    Optional<TaskPlan> planOpt = planStore.findOrCreate(context.taskId(), definition);
    if (planOpt.isEmpty()) {
      return AgentRunResult.failed("no plan definition for task type: " + context.taskType());
    }
    TaskPlan plan = planOpt.get();
    if (TaskPlan.STATUS_DONE.equals(plan.getStatus())) {
      return AgentRunResult.done("plan already done");
    }
    if (!TaskPlan.STATUS_ACTIVE.equals(plan.getStatus())) {
      return AgentRunResult.failed("plan is not active: " + plan.getStatus());
    }

    Map<String, Object> prevOutput = null;
    for (TaskPlanStep step : planStore.listSteps(plan.getId())) {
      if (TaskPlanStep.STATUS_DONE.equals(step.getStatus())
          || TaskPlanStep.STATUS_SKIPPED.equals(step.getStatus())) {
        // 恢复重跑：已完成步骤跳过，输出从库里读回继续传递。
        prevOutput = step.getOutputJson();
        continue;
      }
      if (TaskPlanStep.STATUS_SUSPENDED.equals(step.getStatus())) {
        return AgentRunResult.suspended(
            TaskStep.AWAITING_APPROVAL, "plan step suspended: " + step.getStepKey());
      }
      if (TaskPlanStep.STATUS_FAILED.equals(step.getStatus())) {
        // 留在 FAILED 说明重试预算已耗尽（未耗尽时 failStep 会回 PENDING）。
        return AgentRunResult.failed(
            "plan step failed: " + step.getStepKey() + " - " + step.getErrorMessage());
      }
      // PENDING / RUNNING（RUNNING = 上次执行中崩溃遗留）
      StepOutcome outcome = executeStep(context, step, prevOutput);
      if (outcome.terminal() != null) {
        return outcome.terminal();
      }
      prevOutput = outcome.output();
    }

    planStore.markPlanStatus(context, plan.getId(), TaskPlan.STATUS_DONE);
    return AgentRunResult.done("plan completed: " + context.taskType());
  }

  /** 执行单个步骤。返回 terminal != null 表示整个任务本轮到此为止（挂起/失败/重投）。 */
  private StepOutcome executeStep(
      TaskRunContext context, TaskPlanStep step, Map<String, Object> prevOutput) {
    String taskId = context.taskId();
    if (!planStore.claimStep(context, step.getId())) {
      // 状态已变化：交回任务重投读取最新步骤，不能挂起到没有唤醒事件的状态。
      throw new PlanStepRetryException(step.getStepKey(), "step changed before execution");
    }
    // RUNNING 遗留也已重新核对任务租约；Runner 仍必须幂等或无外部写副作用。

    StepRunner runner = runnersByType.get(step.getStepType());
    Map<String, Object> input = mergedInput(step, prevOutput);
    StepRunner.StepResult result;
    try {
      result =
          runner == null
              ? StepRunner.StepResult.failed("no runner for step type: " + step.getStepType())
              : runner.run(new StepRunner.StepRunContext(taskId, step, input));
      if (result == null || result.outcome() == null) {
        result = StepRunner.StepResult.failed("runner returned no outcome");
      }
    } catch (Exception e) {
      log.warn(
          "[plan] step threw taskId={} step={} reason={}",
          taskId,
          step.getStepKey(),
          e.getMessage());
      result = StepRunner.StepResult.failed(e.getMessage());
    }

    switch (result.outcome()) {
      case DONE -> {
        planStore.completeStep(context, step, result.output());
        log.info("[plan] step done taskId={} step={}", taskId, step.getStepKey());
        return StepOutcome.next(result.output());
      }
      case SUSPEND -> {
        if (!planStore.suspendStep(context, step.getId(), result.pendingRef())) {
          throw new PlanStepRetryException(step.getStepKey(), "step changed before suspension");
        }
        return StepOutcome.terminal(
            AgentRunResult.suspended(TaskStep.AWAITING_APPROVAL, result.message()));
      }
      default -> {
        boolean retryScheduled = planStore.failStep(context, step, result.message());
        if (retryScheduled) {
          // 步骤已回 PENDING；抛回任务级重试（requeue）驱动下一轮 run()。
          throw new PlanStepRetryException(step.getStepKey(), result.message());
        }
        return StepOutcome.terminal(
            AgentRunResult.failed(
                "plan step failed: " + step.getStepKey() + " - " + result.message()));
      }
    }
  }

  /** 模板 input + 上一步输出（key="prev"）的合并副本。 */
  private Map<String, Object> mergedInput(TaskPlanStep step, Map<String, Object> prevOutput) {
    Map<String, Object> merged = new HashMap<>();
    if (step.getInputJson() != null) {
      merged.putAll(step.getInputJson());
    }
    if (prevOutput != null) {
      merged.put("prev", prevOutput);
    }
    return merged;
  }

  /** 步骤执行的内部结果：要么继续下一步（携带输出），要么终结本轮。 */
  private record StepOutcome(Map<String, Object> output, AgentRunResult terminal) {

    static StepOutcome next(Map<String, Object> output) {
      return new StepOutcome(output, null);
    }

    static StepOutcome terminal(AgentRunResult result) {
      return new StepOutcome(null, result);
    }
  }

  /** 步骤已安排重试时抛出：让 TaskWorker 按任务级 requeue 驱动下一轮执行。 */
  public static class PlanStepRetryException extends RuntimeException {

    public PlanStepRetryException(String stepKey, String reason) {
      super("plan step retry: " + stepKey + " - " + reason);
    }
  }
}
