package com.personaos.content;

import com.personaos.mcp.PendingToolCallMapper;
import com.personaos.mcp.ToolApprovalDecisionEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 从 PostgreSQL 重放尚未消费的内容审批结果。
 *
 * <p>覆盖事件丢失、通知早于 checkpoint、Worker 尚未写入 SUSPENDED 三种窗口。
 * 这里只重放业务结果，绝不再次调用外部工具；每条结果由监听器独立事务消费。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ContentApprovalReconcileJob {
    private final PendingToolCallMapper pendingMapper;
    private final ContentToolApprovalListener listener;

    /** 每分钟补偿一次；单条失败不阻止其他审批继续恢复。 */
    @Scheduled(fixedDelayString = "${personaos.content.reconcile-interval-ms:60000}")
    public void reconcile() {
        for (var pending : pendingMapper.findContentDecisionsToReconcile()) {
            try {
                listener.onToolApprovalDecision(new ToolApprovalDecisionEvent(
                        pending.getId(), pending.getToolName(), pending.getTaskId(), pending.getAgentName(),
                        pending.getStatus(), "EXECUTED".equals(pending.getStatus()), pending.getResultContent()));
            } catch (Exception e) {
                log.warn("[content] approval reconciliation failed pendingId={}", pending.getId(), e);
            }
        }
    }
}
