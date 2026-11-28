package com.personaos.runtime;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 规范 JSON、操作域、冲突与数据库提交顺序的回归。 */
class TaskSubmissionStoreTest {
    private final TaskSnapshotStore snapshots = mock(TaskSnapshotStore.class);
    private final TaskSubmissionMapper mapper = mock(TaskSubmissionMapper.class);
    private final TaskSubmissionStore store = new TaskSubmissionStore(snapshots, mapper);

    @Test
    void canonicalObjectOrderReusesKeyButDifferentPayloadConflicts() {
        when(mapper.insert(any(), any(), any(), any())).thenReturn(1);
        store.accept(state("{\"a\":1,\"nested\":{\"x\":1,\"y\":2}}"), "console:produce", "key");
        var hash = ArgumentCaptor.forClass(String.class);
        verify(mapper).insert(eq("console:produce"), eq("key"), hash.capture(), eq("new"));
        reset(snapshots);
        when(mapper.insert(any(), any(), any(), any())).thenReturn(0);
        when(mapper.find("console:produce", "key")).thenReturn(new TaskSubmissionMapper.Submission(hash.getValue(), "original"));
        assertEquals("original", store.accept(state("{\"nested\":{\"y\":2,\"x\":1},\"a\":1}"), "console:produce", "key").taskId());
        assertThrows(TaskSubmissionException.class, () -> store.accept(state("{\"a\":2}"), "console:produce", "key"));
        verifyNoInteractions(snapshots);
    }

    @Test
    void unkeyedSubmissionStillCreatesQueuedAndReadyInOneStoreCall() {
        var state = state("{}"); assertTrue(store.accept(state, null, null).created());
        var order = inOrder(snapshots);
        order.verify(snapshots).save(state); order.verify(snapshots).markReady("new", "task accepted and ready for worker");
        verifyNoInteractions(mapper);
    }

    @Test
    void malformedKeyNeverCreatesTask() {
        assertThrows(TaskSubmissionException.class, () -> store.accept(state("{}"), "console:produce", " "));
        verifyNoInteractions(mapper, snapshots);
    }

    private TaskState state(String payload) {
        return TaskState.builder().taskId("new").taskType("TYPE").priority(3).payload(payload)
                .status(TaskStatus.QUEUED).currentStep(TaskStep.QUEUED).build();
    }
}
