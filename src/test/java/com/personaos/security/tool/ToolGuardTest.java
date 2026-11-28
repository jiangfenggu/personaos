package com.personaos.security.tool;

import com.personaos.config.ToolSecurityProperties;
import com.personaos.security.RiskLevel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ToolGuardTest {

    private final ToolSecurityProperties properties = new ToolSecurityProperties();
    private final ToolRiskPolicy riskPolicy = new ToolRiskPolicy(properties);
    private final ApprovalPolicy approvalPolicy = new ApprovalPolicy();
    private final ToolCallAuditStore auditStore = mock(ToolCallAuditStore.class);
    private final ToolGuard guard = new ToolGuard(riskPolicy, approvalPolicy, auditStore);

    @Test
    void readOnlyToolIsAllowedAndAudited() {
        properties.getRiskOverrides().put("read_task_status", RiskLevel.L1_READ_PRIVATE);
        when(auditStore.record(any(), eq(RiskLevel.L1_READ_PRIVATE), eq(ToolDecision.ALLOW))).thenReturn(1L);

        ToolAuthorization auth = guard.authorize(
                new ToolCallRequest("read_task_status", "task-1", "research", "taskId=task-1"));

        assertTrue(auth.allowed());
        assertEquals(RiskLevel.L1_READ_PRIVATE, auth.risk());
        verify(auditStore).record(any(), eq(RiskLevel.L1_READ_PRIVATE), eq(ToolDecision.ALLOW));
    }

    @Test
    void dangerousToolIsDeniedAndAudited() {
        properties.getRiskOverrides().put("delete_file", RiskLevel.L4_DANGEROUS);
        when(auditStore.record(any(), eq(RiskLevel.L4_DANGEROUS), eq(ToolDecision.DENY))).thenReturn(2L);

        ToolAuthorization auth = guard.authorize(
                new ToolCallRequest("delete_file", "task-2", "execution", "path=/etc/x"));

        assertTrue(auth.denied());
        verify(auditStore).record(any(), eq(RiskLevel.L4_DANGEROUS), eq(ToolDecision.DENY));
    }

    @Test
    void unknownToolRequiresApprovalByDefault() {
        when(auditStore.record(any(), any(), eq(ToolDecision.REQUIRE_APPROVAL))).thenReturn(3L);

        ToolAuthorization auth = guard.authorize(
                new ToolCallRequest("mystery_tool", "task-3", "execution", null));

        assertTrue(auth.needsApproval());
        assertEquals(RiskLevel.L3_EXTERNAL_WRITE, auth.risk());
    }
}
