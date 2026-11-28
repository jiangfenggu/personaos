package com.personaos.runtime;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskSnapshotStoreTest {

    private final TaskStateMapper taskStateMapper = mock(TaskStateMapper.class);
    private final TaskStateTransitionMapper transitionMapper = mock(TaskStateTransitionMapper.class);
    private final TaskEventStore taskEventStore = mock(TaskEventStore.class);
    private final TaskSnapshotStore store = new TaskSnapshotStore(taskStateMapper, transitionMapper, taskEventStore);

    @Test
    void stepWriteRequiresCurrentRunningAndUnexpiredClaim() {
        TaskState state = TaskState.builder().taskId("task-lease").status(TaskStatus.RUNNING)
                .claimedBy("new-owner").leaseExpiresAt(LocalDateTime.now().plusMinutes(1)).build();
        when(taskStateMapper.lockForClaimCheck("task-lease")).thenReturn(state);
        store.requireActiveClaim("task-lease", "new-owner");
        assertThrows(IllegalStateException.class, () -> store.requireActiveClaim("task-lease", "old-owner"));
        state.setLeaseExpiresAt(LocalDateTime.now().minusSeconds(1));
        assertThrows(IllegalStateException.class, () -> store.requireActiveClaim("task-lease", "new-owner"));
        state.setLeaseExpiresAt(LocalDateTime.now().plusMinutes(1));
        state.setStatus(TaskStatus.READY);
        assertThrows(IllegalStateException.class, () -> store.requireActiveClaim("task-lease", "new-owner"));
        assertThrows(IllegalStateException.class, () -> store.requireActiveClaim("task-lease", null));
    }

    @Test
    void saveCreatesInitialQueuedSnapshotAndTransitionLog() {
        TaskState state = TaskState.builder()
                .taskId("task-1")
                .taskType("SOCIAL_REPLY")
                .status(TaskStatus.QUEUED)
                .currentStep(TaskStep.QUEUED)
                .createdAt(LocalDateTime.now())
                .build();

        store.save(state);

        verify(taskStateMapper).insert(state);
        ArgumentCaptor<TaskStateTransition> transitionCaptor =
                ArgumentCaptor.forClass(TaskStateTransition.class);
        verify(transitionMapper).insert(transitionCaptor.capture());

        TaskStateTransition transition = transitionCaptor.getValue();
        assertEquals("task-1", transition.getTaskId());
        assertEquals(null, transition.getFromStatus());
        assertEquals(TaskStatus.QUEUED, transition.getToStatus());
        assertEquals(TaskStep.QUEUED, transition.getToStep());
    }

    @Test
    void updateStatusRejectsIllegalTransitionFromDoneToRunning() {
        when(taskStateMapper.selectById("task-2")).thenReturn(TaskState.builder()
                .taskId("task-2")
                .taskType("SOCIAL_REPLY")
                .status(TaskStatus.DONE)
                .currentStep(TaskStep.COMPLETED)
                .createdAt(LocalDateTime.now())
                .build());

        assertThrows(IllegalStateException.class, () ->
                store.updateStatus("task-2", TaskStatus.RUNNING, TaskStep.RUNNING, null));
    }

    @Test
    void updateStatusRejectsDirectQueuedToRunningTransition() {
        when(taskStateMapper.selectById("task-4")).thenReturn(TaskState.builder()
                .taskId("task-4")
                .taskType("SOCIAL_REPLY")
                .status(TaskStatus.QUEUED)
                .currentStep(TaskStep.QUEUED)
                .createdAt(LocalDateTime.now())
                .build());

        assertThrows(IllegalStateException.class, () ->
                store.updateStatus("task-4", TaskStatus.RUNNING, TaskStep.RUNNING, null));
    }

    @Test
    void markReadyPromotesQueuedTaskToReady() {
        when(taskStateMapper.selectById("task-5")).thenReturn(TaskState.builder()
                .taskId("task-5")
                .taskType("SOCIAL_REPLY")
                .status(TaskStatus.QUEUED)
                .currentStep(TaskStep.QUEUED)
                .createdAt(LocalDateTime.now())
                .build());

        store.markReady("task-5", "ready for worker");

        ArgumentCaptor<TaskState> stateCaptor = ArgumentCaptor.forClass(TaskState.class);
        verify(taskStateMapper).updateById(stateCaptor.capture());
        assertEquals(TaskStatus.READY, stateCaptor.getValue().getStatus());
        assertEquals(TaskStep.READY, stateCaptor.getValue().getCurrentStep());
    }

    @Test
    void archiveAllowsDoneTaskToLeaveActiveBoard() {
        when(taskStateMapper.selectById("task-6")).thenReturn(TaskState.builder()
                .taskId("task-6")
                .taskType("SOCIAL_REPLY")
                .status(TaskStatus.DONE)
                .currentStep(TaskStep.COMPLETED)
                .createdAt(LocalDateTime.now())
                .build());

        store.archive("task-6", "hide from active board");

        ArgumentCaptor<TaskState> stateCaptor = ArgumentCaptor.forClass(TaskState.class);
        verify(taskStateMapper).updateById(stateCaptor.capture());
        assertEquals(TaskStatus.ARCHIVED, stateCaptor.getValue().getStatus());
        assertEquals(TaskStep.ARCHIVED, stateCaptor.getValue().getCurrentStep());
    }

    @Test
    void updateStatusPersistsSnapshotAndTransitionLog() {
        when(taskStateMapper.selectById("task-3")).thenReturn(TaskState.builder()
                .taskId("task-3")
                .taskType("SOCIAL_REPLY")
                .status(TaskStatus.RUNNING)
                .currentStep(TaskStep.GENERATE_DRAFT)
                .createdAt(LocalDateTime.now())
                .build());

        store.updateStatus("task-3", TaskStatus.SUSPENDED, TaskStep.AWAITING_APPROVAL,
                "draft awaiting owner approval", "draft-1");

        ArgumentCaptor<TaskState> stateCaptor = ArgumentCaptor.forClass(TaskState.class);
        verify(taskStateMapper).updateById(stateCaptor.capture());
        assertEquals(TaskStatus.SUSPENDED, stateCaptor.getValue().getStatus());
        assertEquals(TaskStep.AWAITING_APPROVAL, stateCaptor.getValue().getCurrentStep());
        assertEquals("draft-1", stateCaptor.getValue().getDraftId());

        verify(transitionMapper).insert(any(TaskStateTransition.class));
    }

    @Test
    void tryClaimRecordsTransitionWhenAtomicClaimWins() {
        when(taskStateMapper.claim(eq("task-7"), eq("worker"),
                any(LocalDateTime.class), any(LocalDateTime.class))).thenReturn(1);
        when(taskStateMapper.selectById("task-7")).thenReturn(TaskState.builder()
                .taskId("task-7")
                .taskType("SOCIAL_REPLY")
                .status(TaskStatus.RUNNING)
                .currentStep(TaskStep.RUNNING)
                .createdAt(LocalDateTime.now())
                .build());

        Optional<TaskState> claimed = store.tryClaim("task-7", "worker", Duration.ofSeconds(60));

        assertTrue(claimed.isPresent());
        verify(transitionMapper).insert(any(TaskStateTransition.class));
    }

    @Test
    void tryClaimReturnsEmptyAndSkipsTransitionWhenClaimLost() {
        when(taskStateMapper.claim(eq("task-8"), eq("worker"),
                any(LocalDateTime.class), any(LocalDateTime.class))).thenReturn(0);

        Optional<TaskState> claimed = store.tryClaim("task-8", "worker", Duration.ofSeconds(60));

        assertFalse(claimed.isPresent());
        verify(transitionMapper, never()).insert(any(TaskStateTransition.class));
    }

    @Test
    void renewLeaseUpdatesHeartbeatWithoutTransitionLog() {
        when(taskStateMapper.renewLease(eq("task-9"), eq("dispatcher"),
                any(LocalDateTime.class), any(LocalDateTime.class))).thenReturn(1);

        assertTrue(store.renewLease("task-9", "dispatcher", Duration.ofSeconds(60)));

        verify(taskStateMapper).renewLease(eq("task-9"), eq("dispatcher"),
                any(LocalDateTime.class), any(LocalDateTime.class));
        verify(transitionMapper, never()).insert(any(TaskStateTransition.class));
    }

    @Test
    void renewLeaseReturnsFalseWhenTaskIsNoLongerOwnedByWorker() {
        when(taskStateMapper.renewLease(eq("task-10"), eq("worker"),
                any(LocalDateTime.class), any(LocalDateTime.class))).thenReturn(0);

        assertFalse(store.renewLease("task-10", "worker", Duration.ofSeconds(60)));
    }
}
