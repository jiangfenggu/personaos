package com.personaos.execution;

import com.personaos.runtime.TaskQueue;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.AdminHttpGuard;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ExecutionController} 单元测试。
 *
 * <p>验证入队入口的三条关键路径：鉴权拦截时不入队、缺 toolName 返回 400 不入队、
 * 正常请求把 EXECUTION_TOOL_CALL 任务放入队列。</p>
 */
class ExecutionControllerTest {

    private final TaskQueue taskQueue = mock(TaskQueue.class);
    private final AdminHttpGuard adminHttpGuard = mock(AdminHttpGuard.class);
    private final ExecutionController controller = new ExecutionController(taskQueue, adminHttpGuard);

    @Test
    void blockedWhenGuardRejects() {
        ResponseEntity<Map<String, Object>> blocked = ResponseEntity.status(401).body(Map.of("error", "unauthorized"));
        when(adminHttpGuard.guard(any())).thenReturn(blocked);

        ResponseEntity<?> response = controller.submitToolCall("bad-token", Map.of("toolName", "read_task_status"));

        assertEquals(401, response.getStatusCode().value());
        // 鉴权失败绝不入队。
        verify(taskQueue, never()).submitSystemTask(any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void rejectsMissingToolName() {
        when(adminHttpGuard.guard(any())).thenReturn(null);

        ResponseEntity<?> response = controller.submitToolCall("admin", Map.of());

        assertEquals(400, response.getStatusCode().value());
        verify(taskQueue, never()).submitSystemTask(any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void rejectsNonObjectArguments() {
        when(adminHttpGuard.guard(any())).thenReturn(null);

        ResponseEntity<?> response = controller.submitToolCall("admin",
                Map.of("toolName", "read_task_status", "arguments", "not-an-object"));

        assertEquals(400, response.getStatusCode().value());
        verify(taskQueue, never()).submitSystemTask(any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void enqueuesValidToolCall() {
        when(adminHttpGuard.guard(any())).thenReturn(null);
        when(taskQueue.submitSystemTask(eq(TaskTypes.EXECUTION_TOOL_CALL), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn("task-123");

        ResponseEntity<?> response = controller.submitToolCall("admin",
                Map.of("toolName", "read_task_status", "arguments", Map.of("taskId", "t-1")));

        assertEquals(200, response.getStatusCode().value());
        verify(taskQueue).submitSystemTask(eq(TaskTypes.EXECUTION_TOOL_CALL), any(), org.mockito.ArgumentMatchers.anyInt());
    }
}
