package com.personaos.dream;

import com.personaos.approval.model.DraftMessage;
import com.personaos.memory.longterm.model.MemoryRecallLog;
import com.personaos.runtime.TaskEvent;
import com.personaos.runtime.TaskRun;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;

class DreamEngineTest {

    private final DreamEngine engine = new DreamEngine();

    @Test
    void analyzeGeneratesRuleBasedInsights() {
        LocalDateTime now = LocalDateTime.now();
        DreamInput input = new DreamInput(
                now.minusHours(24),
                now,
                List.of(failedRun("task-1", "social"), failedRun("task-2", "social")),
                List.of(successRun("task-4", "research"), successRun("task-5", "research"),
                        successRun("task-6", "research")),
                List.of(pendingDraft("draft-1", now.minusMinutes(5))),
                List.of(rejectedDraft("draft-2"), rejectedDraft("draft-3")),
                List.of(gatewayFailure(1L, "WECHAT"), gatewayFailure(2L, "WECHAT")),
                List.of(emptyRecall(1L), emptyRecall(2L), emptyRecall(3L))
        );

        List<DreamInsight> insights = engine.analyze(input);

        assertTrue(hasType(insights, DreamInsightType.TASK_FAILURE_PATTERN));
        assertTrue(hasType(insights, DreamInsightType.DRAFT_APPROVAL_STUCK));
        assertTrue(hasType(insights, DreamInsightType.DRAFT_REJECTION_PATTERN));
        assertTrue(hasType(insights, DreamInsightType.GATEWAY_FAILURE_PATTERN));
        assertTrue(hasType(insights, DreamInsightType.RECALL_GAP));
    }

    private boolean hasType(List<DreamInsight> insights, DreamInsightType type) {
        return insights.stream().anyMatch(insight -> type.name().equals(insight.getInsightType()));
    }

    private TaskRun failedRun(String taskId, String agentName) {
        return TaskRun.builder()
                .runId(UUID.randomUUID())
                .taskId(taskId)
                .agentName(agentName)
                .outcome("FAILED")
                .startedAt(LocalDateTime.now())
                .build();
    }

    private TaskRun successRun(String taskId, String agentName) {
        return TaskRun.builder()
                .runId(UUID.randomUUID())
                .taskId(taskId)
                .agentName(agentName)
                .outcome("SUCCESS")
                .startedAt(LocalDateTime.now())
                .build();
    }

    private DraftMessage pendingDraft(String draftId, LocalDateTime expiresAt) {
        return DraftMessage.builder()
                .draftId(draftId)
                .taskId("task-" + draftId)
                .channel("WECHAT")
                .toId("friend")
                .status("PENDING")
                .expiresAt(expiresAt)
                .build();
    }

    private DraftMessage rejectedDraft(String draftId) {
        return DraftMessage.builder()
                .draftId(draftId)
                .channel("WECHAT")
                .toId("friend")
                .status("REJECTED")
                .handledAt(LocalDateTime.now())
                .build();
    }

    private TaskEvent gatewayFailure(Long id, String channel) {
        return TaskEvent.builder()
                .id(id)
                .kind("gateway_send_failed")
                .payload(Map.of("channel", channel))
                .createdAt(LocalDateTime.now())
                .build();
    }

    private MemoryRecallLog emptyRecall(Long id) {
        return MemoryRecallLog.builder()
                .id(id)
                .recalledMemoryIds("")
                .createdAt(LocalDateTime.now())
                .build();
    }
}
