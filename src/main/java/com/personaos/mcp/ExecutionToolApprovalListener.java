package com.personaos.mcp;

import com.personaos.runtime.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/** Execution 单工具任务审批完成后直接回写结果，不再次调度并执行同一工具。 */
@Component
@RequiredArgsConstructor
public class ExecutionToolApprovalListener {
    private final TaskSnapshotStore snapshots;

    /**
     * 消费审批终态；事件早于任务挂起时保持原状，由恢复任务再次对账。
     * @param event 已持久化的工具终态
     */
    @EventListener
    @Transactional
    public void onDecision(ToolApprovalDecisionEvent event) {
        if (event == null || !"execution".equals(event.agentName()) || !StringUtils.hasText(event.taskId())) return;
        TaskState state = snapshots.load(event.taskId());
        if (state == null || !TaskTypes.EXECUTION_TOOL_CALL.equals(state.getTaskType())) return;
        if (event.success()) {
            if (snapshots.transitionFrom(event.taskId(), TaskStatus.SUSPENDED, TaskStatus.RESUMED,
                    TaskStep.COMPLETED, "tool approval executed")) {
                if (!snapshots.transitionFrom(event.taskId(), TaskStatus.RESUMED, TaskStatus.DONE,
                        TaskStep.COMPLETED, "tool approval executed")) {
                    throw new IllegalStateException("execution approval completion lost task state");
                }
            }
        } else {
            snapshots.transitionFrom(event.taskId(), TaskStatus.SUSPENDED, TaskStatus.FAILED,
                    TaskStep.FAILED, "tool approval " + event.status());
        }
    }
}
