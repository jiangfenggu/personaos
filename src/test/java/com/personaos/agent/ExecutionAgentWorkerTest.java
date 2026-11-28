package com.personaos.agent;

import com.personaos.mcp.McpToolResult;
import com.personaos.mcp.McpToolService;
import com.personaos.runtime.TaskStep;
import com.personaos.runtime.TaskTypes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExecutionAgentWorkerTest {

    private final McpToolService mcpToolService = mock(McpToolService.class);
    private final ExecutionAgentWorker worker = new ExecutionAgentWorker(mcpToolService);

    @Test
    void supportsExecutionToolCallOnly() {
        assertTrue(worker.descriptor().supports(TaskTypes.EXECUTION_TOOL_CALL));
    }

    @Test
    void successfulToolCallCompletesTask() {
        when(mcpToolService.callTool("read_status", "{\"taskId\":\"t1\"}", "task-1", "execution", "execution-tool"))
                .thenReturn(McpToolResult.ok("status ready"));

        AgentRunResult result = worker.run(new TaskRunContext(
                "task-1",
                TaskTypes.EXECUTION_TOOL_CALL,
                "{\"toolName\":\"read_status\",\"arguments\":{\"taskId\":\"t1\"}}",
                0));

        assertEquals(TaskStep.COMPLETED, result.currentStep());
        assertTrue(result.reason().contains("status ready"));
        verify(mcpToolService).callTool("read_status", "{\"taskId\":\"t1\"}", "task-1", "execution", "execution-tool");
    }

    @Test
    void pendingApprovalSuspendsTask() {
        when(mcpToolService.callTool("send_message", "{\"to\":\"owner\"}", "task-2", "execution", "execution-tool"))
                .thenReturn(McpToolResult.pendingApproval(42L));

        AgentRunResult result = worker.run(new TaskRunContext(
                "task-2",
                TaskTypes.EXECUTION_TOOL_CALL,
                "{\"toolName\":\"send_message\",\"arguments\":{\"to\":\"owner\"}}",
                0));

        assertEquals(TaskStep.AWAITING_APPROVAL, result.currentStep());
        assertTrue(result.reason().contains("42"));
    }

    @Test
    void blockedToolFailsTask() {
        when(mcpToolService.callTool("delete_file", "{}", "task-3", "execution", "execution-tool"))
                .thenReturn(McpToolResult.blocked("denied by policy"));

        AgentRunResult result = worker.run(new TaskRunContext(
                "task-3",
                TaskTypes.EXECUTION_TOOL_CALL,
                "{\"toolName\":\"delete_file\"}",
                0));

        assertEquals(TaskStep.FAILED, result.currentStep());
        assertTrue(result.reason().contains("denied by policy"));
    }

    @Test
    void invalidArgumentsShapeIsRejectedBeforeToolCall() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () ->
                worker.run(new TaskRunContext(
                        "task-4",
                        TaskTypes.EXECUTION_TOOL_CALL,
                        "{\"toolName\":\"read_status\",\"arguments\":[\"task-1\"]}",
                        0)));

        assertTrue(error.getMessage().contains("JSON 对象"));
    }
}
