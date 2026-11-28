package com.personaos.runtime;

import com.personaos.approval.service.DraftService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证遗留长任务入口仍遵守运行时原子领取规则。
 */
class LongTaskEngineTest {

    private final TaskSnapshotStore snapshotStore = mock(TaskSnapshotStore.class);
    private final DraftService draftService = mock(DraftService.class);
    private final LongTaskEngine engine = new LongTaskEngine(snapshotStore, draftService);

    @Test
    void executeSocialReplyClaimsBeforeGeneratingDraft() {
        TaskState claimed = TaskState.builder()
                .taskId("task-1")
                .status(TaskStatus.RUNNING)
                .currentStep(TaskStep.RUNNING)
                .build();
        when(snapshotStore.tryClaim(eq("task-1"), eq("long-task-engine"), any(Duration.class)))
                .thenReturn(Optional.of(claimed));
        when(draftService.saveDraftAndNotify(
                eq("task-1"), eq("friend"), eq("好友"), eq("hi"), any(), eq("LONG_TASK_ENGINE")))
                .thenReturn("draft-1");

        engine.executeSocialReply("task-1", "friend", "好友", "hi");

        verify(snapshotStore).tryClaim(eq("task-1"), eq("long-task-engine"), any(Duration.class));
        verify(draftService).saveDraftAndNotify(
                eq("task-1"), eq("friend"), eq("好友"), eq("hi"), any(), eq("LONG_TASK_ENGINE"));
        verify(snapshotStore).updateStatus(
                "task-1", TaskStatus.SUSPENDED, TaskStep.AWAITING_APPROVAL,
                "draft awaiting owner approval", "draft-1");
    }

    @Test
    void executeSocialReplyReturnsWhenClaimLost() {
        when(snapshotStore.tryClaim(eq("task-2"), eq("long-task-engine"), any(Duration.class)))
                .thenReturn(Optional.empty());

        engine.executeSocialReply("task-2", "friend", "好友", "hi");

        verify(draftService, never()).saveDraftAndNotify(any(), any(), any(), any(), any(), any());
    }
}
