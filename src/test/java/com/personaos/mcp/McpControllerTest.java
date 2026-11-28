package com.personaos.mcp;

import com.personaos.config.McpProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证 MCP HTTP 入口的总开关和可选管理令牌保护。
 */
class McpControllerTest {

    private final McpToolService mcpToolService = mock(McpToolService.class);
    private final ToolApprovalService toolApprovalService = mock(ToolApprovalService.class);
    private final McpProperties properties = new McpProperties();
    private final McpController controller = new McpController(mcpToolService, toolApprovalService, properties);

    @Test
    void recoveryRequiresConfiguredMatchingToken() {
        properties.setEnabled(true);
        assertEquals(HttpStatus.FORBIDDEN, controller.recovery(null).getStatusCode());
        properties.setApprovalToken("secret");
        assertEquals(HttpStatus.FORBIDDEN, controller.recovery("wrong").getStatusCode());
        verifyNoInteractions(toolApprovalService);
    }
    @Test
    void staleReconciliationReturnsConflict() {
        properties.setEnabled(true); properties.setApprovalToken("secret");
        assertEquals(HttpStatus.CONFLICT, controller.reconcile("secret",
            new McpController.ReconcileRequest(1L, "old", "NOT_EXECUTED", null, "checked")).getStatusCode());
    }
    @Test
    void invalidReconciliationReturnsBadRequest() {
        properties.setEnabled(true); properties.setApprovalToken("secret");
        when(toolApprovalService.reconcile(1L, "t", "EXECUTED", null, "checked")).thenThrow(new IllegalArgumentException("result required"));
        assertEquals(HttpStatus.BAD_REQUEST, controller.reconcile("secret",
            new McpController.ReconcileRequest(1L, "t", "EXECUTED", null, "checked")).getStatusCode());
    }

    @Test
    void pendingReturnsUnavailableWhenMcpDisabled() {
        ResponseEntity<?> response = controller.pending(null);

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        verifyNoInteractions(toolApprovalService);
    }

    @Test
    void approveReturnsUnavailableWhenMcpDisabled() {
        ResponseEntity<?> response = controller.approve(null, new McpController.DecisionRequest(1L));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        verifyNoInteractions(toolApprovalService);
    }

    @Test
    void rejectReturnsUnavailableWhenMcpDisabled() {
        ResponseEntity<?> response = controller.reject(null, new McpController.DecisionRequest(1L));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        verifyNoInteractions(toolApprovalService);
    }

    @Test
    void pendingRejectedWhenTokenNotConfigured() {
        properties.setEnabled(true);

        ResponseEntity<?> response = controller.pending("anything");

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(toolApprovalService);
    }

    @Test
    void allReadEndpointsFailClosed() {
        properties.setEnabled(true);
        for (String token : new String[]{null, "wrong"}) {
            assertEquals(HttpStatus.FORBIDDEN, controller.status(token).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN, controller.tools(token).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN, controller.pending(token).getStatusCode());
        }
        properties.setApprovalToken("secret");
        assertEquals(HttpStatus.FORBIDDEN, controller.status(null).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.tools("wrong").getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.pending("wrong").getStatusCode());
        verifyNoInteractions(mcpToolService, toolApprovalService);
    }

    @Test
    void approveRejectedWhenTokenNotConfigured() {
        // 变更端点 fail-closed：未配置 approval-token 时 approve 必须拒绝，
        // 否则任何能访问端口的进程都能批准 L3 外部写工具。
        properties.setEnabled(true);

        ResponseEntity<?> response = controller.approve("anything", new McpController.DecisionRequest(1L));

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(toolApprovalService);
    }

    @Test
    void rejectRejectedWhenTokenNotConfigured() {
        properties.setEnabled(true);

        ResponseEntity<?> response = controller.reject("anything", new McpController.DecisionRequest(1L));

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(toolApprovalService);
    }

    @Test
    void callRejectedWhenTokenNotConfigured() {
        properties.setEnabled(true);

        ResponseEntity<?> response =
                controller.call("anything", new McpController.CallRequest("tool", "{}", null, null));

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(mcpToolService);
    }

    @Test
    void approveReturnsForbiddenWhenTokenInvalid() {
        properties.setEnabled(true);
        properties.setApprovalToken("secret");

        ResponseEntity<?> response = controller.approve("wrong", new McpController.DecisionRequest(1L));

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(toolApprovalService);
    }

    @Test
    void approveAllowsWhenTokenMatches() {
        properties.setEnabled(true);
        properties.setApprovalToken("secret");
        when(toolApprovalService.approve(1L)).thenReturn(McpToolResult.ok("done"));

        ResponseEntity<?> response = controller.approve("secret", new McpController.DecisionRequest(1L));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(toolApprovalService).approve(1L);
    }

    @Test
    void rejectAllowsWhenTokenMatches() {
        properties.setEnabled(true);
        properties.setApprovalToken("secret");
        when(toolApprovalService.reject(2L)).thenReturn(true);

        ResponseEntity<?> response = controller.reject("secret", new McpController.DecisionRequest(2L));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(toolApprovalService).reject(2L);
    }

    @Test
    void toolsRequiresTokenWhenMcpEnabled() {
        properties.setEnabled(true);
        properties.setApprovalToken("secret");
        when(mcpToolService.listTools()).thenReturn(List.of());

        ResponseEntity<?> response = controller.tools("secret");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(mcpToolService).listTools();
    }

    @Test
    void callRejectsBlankToolName() {
        properties.setEnabled(true);
        properties.setApprovalToken("secret");

        ResponseEntity<?> response = controller.call("secret", new McpController.CallRequest("", "{}", null, null));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(mcpToolService);
    }
}
