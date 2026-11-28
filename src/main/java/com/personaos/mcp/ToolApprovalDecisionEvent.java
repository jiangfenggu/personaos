package com.personaos.mcp;

/**
 * 工具审批决策事件。
 *
 * <p>该事件只在主人对 {@link PendingToolCall} 做出批准或拒绝后发布。它不负责再次执行工具，
 * 也不改变审批安全边界；它的作用是让发起工具调用的业务模块在审批结束后回写自己的业务状态，
 * 例如内容 Agent 把 {@code VIDEO_PENDING_APPROVAL} 推进到 {@code VIDEO_REQUESTED}。</p>
 *
 * @param pendingId 待审批工具调用 ID
 * @param toolName 工具名
 * @param taskId 关联任务 ID，可为空
 * @param agentName 发起方 Agent 名称，可为空
 * @param status 审批记录最终状态，例如 EXECUTED、FAILED、REJECTED
 * @param success 工具是否成功执行；拒绝和执行失败都为 false
 * @param resultContent 工具返回内容或失败原因，可为空
 */
public record ToolApprovalDecisionEvent(
        Long pendingId,
        String toolName,
        String taskId,
        String agentName,
        String status,
        boolean success,
        String resultContent
) {
}
