package com.personaos.runtime;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskCheckpointStoreTest {

    private final TaskCheckpointMapper mapper = mock(TaskCheckpointMapper.class);
    private final TaskCheckpointStore store = new TaskCheckpointStore(mapper);

    @Test
    void saveInsertsNewCheckpoint() {
        when(mapper.selectOne(any())).thenReturn(null);

        TaskCheckpoint checkpoint = store.save("task-1", "content", "SCRIPT_GENERATED",
                TaskCheckpointStore.STATUS_DONE, Map.of("contentPieceId", 1L), "VIDEO_APPROVAL_REQUESTED");

        assertEquals("task-1", checkpoint.getTaskId());
        assertEquals("SCRIPT_GENERATED", checkpoint.getStepKey());
        assertEquals(TaskCheckpointStore.STATUS_DONE, checkpoint.getStatus());
        assertEquals(1L, checkpoint.getPayload().get("contentPieceId"));
        verify(mapper).insert(any(TaskCheckpoint.class));
    }

    @Test
    void saveUpdatesExistingCheckpoint() {
        TaskCheckpoint existing = TaskCheckpoint.builder()
                .id(7L)
                .taskId("task-1")
                .agentName("content")
                .stepKey("SCRIPT_GENERATED")
                .status(TaskCheckpointStore.STATUS_DONE)
                .payload(Map.of())
                .build();
        when(mapper.selectOne(any())).thenReturn(existing);

        TaskCheckpoint checkpoint = store.save("task-1", "content", "SCRIPT_GENERATED",
                TaskCheckpointStore.STATUS_SUSPENDED, Map.of("pendingToolCallId", 9L), "AWAIT_VIDEO_APPROVAL");

        assertEquals(7L, checkpoint.getId());
        assertEquals(TaskCheckpointStore.STATUS_SUSPENDED, checkpoint.getStatus());
        assertEquals(9L, checkpoint.getPayload().get("pendingToolCallId"));
        verify(mapper).updateById(existing);
    }

    @Test
    void saveRejectsBlankTaskId() {
        assertThrows(IllegalArgumentException.class, () ->
                store.save("", "content", "STEP", TaskCheckpointStore.STATUS_DONE, Map.of(), null));
    }
}
