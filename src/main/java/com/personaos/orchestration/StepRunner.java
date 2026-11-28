package com.personaos.orchestration;

import java.util.Map;

/**
 * 步骤执行器 SPI。每种 {@code step_type} 一个实现，Spring 自动发现。
 *
 * <p>约定：执行器拿到的 input 已包含上一步输出（key="prev"）。执行器不改步骤状态—— 状态迁移由 {@link PlanExecutor} 统一经 {@link
 * PlanStore} 完成。步骤占位和租约只保护数据库 状态，崩溃恢复仍可能重跑 Runner；外部工具必须经过 MCP 安全、审批和审计链，并保证幂等， 不能用 RUNNING
 * 占位代替外部副作用去重。
 */
public interface StepRunner {

  /** 本执行器处理的步骤类型（TaskPlanStep.TYPE_*）。 */
  String stepType();

  /**
   * 执行一个步骤。
   *
   * @param context 任务与步骤上下文
   * @return 执行结果
   * @throws Exception 不可自处理的异常向上抛，由 PlanExecutor 按步骤级重试策略处理
   */
  StepResult run(StepRunContext context) throws Exception;

  /**
   * 步骤执行上下文。
   *
   * @param taskId 任务 ID
   * @param step 当前步骤（含合并了 prev 输出的 input）
   * @param input 合并后的输入（模板 input + key="prev" 的上一步输出）
   */
  record StepRunContext(
      String taskId,
      TaskPlanStep step,
      Map<String, Object> input,
      com.personaos.agent.TaskRunContext runContext,
      String ownerId,
      String attemptToken) {
    /** v1 兼容构造器没有 v2 写权限；新 Runner 必须检查完整上下文。 */
    public StepRunContext(String taskId, TaskPlanStep step, Map<String, Object> input) {
      this(taskId, step, input, null, null, null);
    }
  }

  /**
   * 步骤执行结果。
   *
   * @param outcome 结果类别
   * @param output 步骤输出（DONE 时供下一步消费）
   * @param pendingRef SUSPEND 时的审批关联键
   * @param message 失败原因或说明
   */
  record StepResult(
      Outcome outcome, Map<String, Object> output, String pendingRef, String message) {

    public enum Outcome {
      DONE,
      SUSPEND,
      FAILED
    }

    public static StepResult done(Map<String, Object> output) {
      return new StepResult(Outcome.DONE, output, null, null);
    }

    public static StepResult suspend(String pendingRef, String message) {
      return new StepResult(Outcome.SUSPEND, null, pendingRef, message);
    }

    public static StepResult failed(String message) {
      return new StepResult(Outcome.FAILED, null, null, message);
    }
  }
}
