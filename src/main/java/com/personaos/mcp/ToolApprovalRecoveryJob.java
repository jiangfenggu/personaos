package com.personaos.mcp;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.LocalDateTime;

/**
 * 恢复 MCP 审批的执行租期和持久化结果通知。
 *
 * <p>PREPARING 超时可重新审批；EXECUTING 超时只能核对。此任务从不调用工具。
 * event_pending 保留终态通知，Execution 的早到事件另按挂起任务对账；内容的早到事件
 * 继续由 ContentApprovalReconcileJob 处理。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ToolApprovalRecoveryJob {
    private final PendingToolCallMapper mapper;
    private final ToolApprovalStore store;
    private final ToolApprovalService service;

    /** 每分钟恢复一次，各条记录独立失败，避免一条异常阻塞整轮。 */
    @Scheduled(fixedDelayString = "${personaos.mcp.recovery-interval-ms:60000}")
    public void recover() {
        for (PendingToolCall pending : mapper.findExpiredAttempts(LocalDateTime.now())) {
            try {
                store.expire(pending);
            } catch (Exception e) {
                log.warn("[mcp-recovery] cannot expire attempt id={}", pending.getId(), e);
            }
        }
        for (PendingToolCall pending : mapper.findUndeliveredDecisions()) {
            service.publishStoredDecision(pending.getId());
        }
        for (PendingToolCall pending : mapper.findExecutionDecisionsToReconcile()) {
            service.publishStoredDecision(pending.getId());
        }
    }
}
