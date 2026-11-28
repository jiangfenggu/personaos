package com.personaos.mcp;

import com.personaos.config.ToolSecurityProperties;
import com.personaos.security.RiskLevel;
import com.personaos.security.tool.ApprovalPolicy;
import com.personaos.security.tool.ToolCallAuditStore;
import com.personaos.security.tool.ToolDecision;
import com.personaos.security.tool.ToolGuard;
import com.personaos.security.tool.ToolRiskPolicy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证 MCP 工具调用强制经 ToolGuard：只读执行、危险拒绝、需审批的走审批挂起（不绕过安全裁决）。
 */
class McpToolServiceTest {

    private final ToolSecurityProperties toolProperties = new ToolSecurityProperties();
    private final ToolCallAuditStore auditStore = mock(ToolCallAuditStore.class);
    private final ToolGuard toolGuard =
            new ToolGuard(new ToolRiskPolicy(toolProperties), new ApprovalPolicy(), auditStore);
    private final McpToolRegistry registry = mock(McpToolRegistry.class);
    private final ToolApprovalService toolApprovalService = mock(ToolApprovalService.class);
    private final McpToolService service =
            new McpToolService(registry, toolGuard, auditStore, toolApprovalService, mock(com.personaos.orchestration.PlanBudgetStore.class));

    @Test
    void readOnlyToolExecutesAndRecordsOutcome() {
        toolProperties.getRiskOverrides().put("read_x", RiskLevel.L1_READ_PRIVATE);
        when(auditStore.record(any(), eq(RiskLevel.L1_READ_PRIVATE), eq(ToolDecision.ALLOW))).thenReturn(1L);
        McpTransport transport = mock(McpTransport.class);
        when(transport.callTool("read_x", "{}")).thenReturn(McpToolResult.ok("data"));
        when(registry.lookupTool("read_x")).thenReturn(ToolLookupResult.found(transport));

        McpToolResult result = service.callTool("read_x", "{}", "task-1", "execution");

        assertTrue(result.success());
        verify(transport).callTool("read_x", "{}");
        verify(auditStore).recordOutcome(1L, "SUCCESS");
        verifyNoInteractions(toolApprovalService);
    }

    @Test
    void serverUnavailableIsAuditedDistinctlyFromNotFound() {
        toolProperties.getRiskOverrides().put("read_x", RiskLevel.L1_READ_PRIVATE);
        when(auditStore.record(any(), eq(RiskLevel.L1_READ_PRIVATE), eq(ToolDecision.ALLOW))).thenReturn(4L);
        when(registry.lookupTool("read_x"))
                .thenReturn(ToolLookupResult.unavailable(java.util.List.of("s1")));

        McpToolResult result = service.callTool("read_x", "{}", "task-4", "execution");

        assertTrue(!result.success());
        verify(auditStore).recordOutcome(4L, "SERVER_UNAVAILABLE");
    }

    @Test
    void dangerousToolIsDeniedAndNeverExecuted() {
        toolProperties.getRiskOverrides().put("delete_x", RiskLevel.L4_DANGEROUS);
        when(auditStore.record(any(), eq(RiskLevel.L4_DANGEROUS), eq(ToolDecision.DENY))).thenReturn(2L);

        McpToolResult result = service.callTool("delete_x", "{}", "task-2", "execution");

        assertTrue(result.blocked());
        verifyNoInteractions(registry, toolApprovalService);
    }

    @Test
    void unregisteredToolGoesToApprovalQueue() {
        // 未登记工具按默认 L3 → REQUIRE_APPROVAL，挂起审批而非直接执行或拒绝。
        when(auditStore.record(any(), any(), eq(ToolDecision.REQUIRE_APPROVAL))).thenReturn(3L);
        when(toolApprovalService.requestApproval(eq("mystery_tool"), any(), any(), any(), any(), eq(3L)))
                .thenReturn(99L);

        McpToolResult result = service.callTool("mystery_tool", "{}", "task-3", "execution");

        assertEquals(99L, result.pendingId());
        verify(toolApprovalService).requestApproval(eq("mystery_tool"), any(), any(), any(), any(), eq(3L));
        verifyNoInteractions(registry);
    }
}
