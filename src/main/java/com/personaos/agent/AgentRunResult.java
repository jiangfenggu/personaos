package com.personaos.agent;

import com.personaos.runtime.TaskStatus;
import com.personaos.runtime.TaskStep;

/**
 * Agent 单次执行后的统一结果。
 *
 * <p>所有业务 Agent 共用本结果对象， 使 Research、Content、Execution 与 Social 使用同一套状态回写语义。 它只描述任务状态机需要知道的结果，不暴露具体
 * Agent 的内部实现。
 *
 * @param status 执行结束后希望写入的生命周期状态
 * @param currentStep 执行结束后希望写入的业务步骤
 * @param reason 失败、挂起或阻塞原因
 * @param draftId 审批草稿 ID，仅在等待主人审批时存在
 */
public record AgentRunResult(
    TaskStatus status, TaskStep currentStep, String reason, String draftId) {

  /**
   * 创建完成结果。
   *
   * @param reason 完成摘要或说明
   * @return 完成结果
   */
  public static AgentRunResult done(String reason) {
    return new AgentRunResult(TaskStatus.DONE, TaskStep.COMPLETED, reason, null);
  }

  /**
   * 创建失败结果。
   *
   * @param reason 失败原因
   * @return 失败结果
   */
  public static AgentRunResult failed(String reason) {
    return new AgentRunResult(TaskStatus.FAILED, TaskStep.FAILED, reason, null);
  }

  /**
   * 创建挂起结果。
   *
   * @param currentStep 当前挂起的业务步骤
   * @param reason 挂起原因
   * @return 挂起结果
   */
  public static AgentRunResult suspended(TaskStep currentStep, String reason) {
    return new AgentRunResult(TaskStatus.SUSPENDED, currentStep, reason, null);
  }

  /**
   * 创建等待审批结果。
   *
   * @param draftId 等待主人审批的草稿 ID
   * @return 等待审批结果
   */
  public static AgentRunResult awaitingApproval(String draftId) {
    return new AgentRunResult(
        TaskStatus.SUSPENDED, TaskStep.AWAITING_APPROVAL, "draft awaiting owner approval", draftId);
  }
}
