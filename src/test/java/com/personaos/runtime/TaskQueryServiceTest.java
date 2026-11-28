package com.personaos.runtime;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskQueryServiceTest {

    private final TaskSnapshotStore taskSnapshotStore = mock(TaskSnapshotStore.class);
    private final TaskRunStore taskRunStore = mock(TaskRunStore.class);
    private final TaskEventStore taskEventStore = mock(TaskEventStore.class);
    private final TaskCheckpointStore taskCheckpointStore = mock(TaskCheckpointStore.class);
    private final TaskQueryService service =
            new TaskQueryService(taskSnapshotStore, taskRunStore, taskEventStore, taskCheckpointStore);

    @Test
    void listsRecentTasksWithParsedStatus() {
        when(taskSnapshotStore.listRecent(TaskStatus.SUSPENDED, TaskTypes.SOCIAL_REPLY, 20))
                .thenReturn(List.of(TaskState.builder().taskId("task-1").build()));

        List<TaskState> tasks = service.listRecentTasks("suspended", TaskTypes.SOCIAL_REPLY, 20);

        assertEquals(1, tasks.size());
        verify(taskSnapshotStore).listRecent(TaskStatus.SUSPENDED, TaskTypes.SOCIAL_REPLY, 20);
    }

    @Test
    void rejectsUnknownStatus() {
        assertThrows(IllegalArgumentException.class,
                () -> service.listRecentTasks("waiting", null, 20));
    }

    @Test
    void listsCheckpointsAfterEnsuringTaskExists() {
        when(taskSnapshotStore.load("task-1")).thenReturn(TaskState.builder().taskId("task-1").build());
        when(taskCheckpointStore.listByTask("task-1"))
                .thenReturn(List.of(TaskCheckpoint.builder().taskId("task-1").stepKey("SCRIPT_GENERATED").build()));

        List<TaskCheckpoint> checkpoints = service.listCheckpoints("task-1");

        assertEquals(1, checkpoints.size());
        verify(taskSnapshotStore).load("task-1");
        verify(taskCheckpointStore).listByTask("task-1");
    }
}
