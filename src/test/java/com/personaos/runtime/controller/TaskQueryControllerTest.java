package com.personaos.runtime.controller;

import com.personaos.runtime.TaskQueryService;
import com.personaos.runtime.TaskCheckpoint;
import com.personaos.runtime.TaskState;
import com.personaos.runtime.TaskStatus;
import com.personaos.runtime.TaskStep;
import com.personaos.runtime.TaskTypes;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskQueryControllerTest {

    private final TaskQueryService service = mock(TaskQueryService.class);
    private final TaskQueryController controller = new TaskQueryController(service);

    @Test
    void listsTaskSnapshots() {
        when(service.listRecentTasks("SUSPENDED", TaskTypes.SOCIAL_REPLY, 10))
                .thenReturn(List.of(TaskState.builder()
                        .taskId("task-1")
                        .taskType(TaskTypes.SOCIAL_REPLY)
                        .status(TaskStatus.SUSPENDED)
                        .currentStep(TaskStep.AWAITING_APPROVAL)
                        .createdAt(LocalDateTime.now())
                        .build()));

        List<TaskQueryController.TaskStateView> views =
                controller.listTasks("SUSPENDED", TaskTypes.SOCIAL_REPLY, 10);

        assertEquals(1, views.size());
        assertEquals("task-1", views.get(0).taskId());
        assertEquals("SUSPENDED", views.get(0).status());
        verify(service).listRecentTasks("SUSPENDED", TaskTypes.SOCIAL_REPLY, 10);
    }

    @Test
    void mapsBadRequest() {
        ResponseEntity<Map<String, Object>> response =
                controller.handleBadRequest(new IllegalArgumentException("bad"));

        assertEquals(400, response.getStatusCode().value());
        assertEquals("BAD_REQUEST", response.getBody().get("code"));
    }

    @Test
    void listsTaskCheckpoints() {
        when(service.listCheckpoints("task-1"))
                .thenReturn(List.of(TaskCheckpoint.builder()
                        .id(1L)
                        .taskId("task-1")
                        .agentName("content")
                        .stepKey("SCRIPT_GENERATED")
                        .status("DONE")
                        .payload(Map.of("contentPieceId", 7))
                        .createdAt(LocalDateTime.now())
                        .updatedAt(LocalDateTime.now())
                        .build()));

        List<TaskQueryController.TaskCheckpointView> views = controller.listCheckpoints("task-1");

        assertEquals(1, views.size());
        assertEquals("SCRIPT_GENERATED", views.get(0).stepKey());
        assertEquals(7, views.get(0).payload().get("contentPieceId"));
    }
}
