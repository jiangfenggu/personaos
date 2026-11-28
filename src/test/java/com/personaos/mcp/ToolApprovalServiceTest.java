package com.personaos.mcp;

import com.personaos.channel.MessageDeliveryService;
import com.personaos.config.McpProperties;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.security.tool.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Approval tests assert dispatch fencing and durable delivery rather than mapper implementation details. */
class ToolApprovalServiceTest {
    private final PendingToolCallMapper mapper = mock(PendingToolCallMapper.class);
    private final McpToolRegistry registry = mock(McpToolRegistry.class);
    private final ToolApprovalStore store = mock(ToolApprovalStore.class);
    private final ToolCallAuditStore audit = mock(ToolCallAuditStore.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ApprovalPolicy policy = mock(ApprovalPolicy.class);
    private final ToolApprovalService service = new ToolApprovalService(mapper, registry,
        mock(MessageDeliveryService.class), mock(OwnerIdentityService.class), audit, events,
        mock(ToolRiskPolicy.class), policy, store, new McpProperties());

    private McpTransport ready() {
        var pending = PendingToolCall.builder().id(5L).toolName("send").argumentsJson("{}")
            .status("PENDING").auditId(21L).build();
        when(mapper.selectById(5L)).thenReturn(pending);
        when(store.reserve(eq(5L), anyString(), any())).thenReturn(true);
        when(store.begin(eq(5L), anyString(), any())).thenReturn(true);
        when(store.settle(eq(5L), anyString(), anyString(), anyString(), nullable(String.class), anyString())).thenReturn(true);
        var transport = mock(McpTransport.class);
        when(registry.lookupTool("send")).thenReturn(ToolLookupResult.found(transport));
        return transport;
    }

    @Test void successfulDispatchIsPersisted() {
        var transport = ready();
        when(transport.callTool("send", "{}")).thenReturn(McpToolResult.ok("sent"));
        assertTrue(service.approve(5L).success());
        verify(store).settle(eq(5L), anyString(), eq("EXECUTING"), eq("EXECUTED"), eq("sent"), anyString());
        verify(transport, times(1)).callTool("send", "{}");
    }
    @Test void interruptedDispatchRequiresReconciliation() {
        var transport = ready();
        when(transport.callTool(anyString(), anyString())).thenThrow(new RuntimeException("connection lost"));
        assertTrue(service.approve(5L).uncertain());
        verify(store).settle(eq(5L), anyString(), eq("EXECUTING"), eq("UNCERTAIN"), anyString(), anyString());
    }
    @Test void expiredPreparationCannotDispatch() {
        var transport = ready();
        when(store.begin(eq(5L), anyString(), any())).thenReturn(false);
        assertFalse(service.approve(5L).success());
        verifyNoInteractions(transport);
    }
    @Test void lateResultIsUncertain() {
        var transport = ready();
        when(transport.callTool("send", "{}")).thenReturn(McpToolResult.ok("sent"));
        when(store.settle(eq(5L), anyString(), eq("EXECUTING"), eq("EXECUTED"), anyString(), anyString())).thenReturn(false);
        assertTrue(service.approve(5L).uncertain());
    }
    @Test void unavailableDiscoveryCanReopenWithoutDispatch() {
        var transport = ready();
        when(registry.lookupTool("send")).thenReturn(ToolLookupResult.unavailable(List.of("server")));
        assertFalse(service.approve(5L).success());
        verify(store).settle(eq(5L), anyString(), eq("PREPARING"), eq("PENDING"), isNull(), anyString());
        verifyNoInteractions(transport);
    }
    @Test void policyDenialPreventsDiscovery() {
        ready();
        when(policy.decide(any())).thenReturn(ToolDecision.DENY);
        assertTrue(service.approve(5L).blocked());
        verify(registry, never()).lookupTool(anyString());
    }
    @Test void duplicateApprovalReturnsStoredResultWithoutDispatch() {
        when(mapper.selectById(5L)).thenReturn(PendingToolCall.builder().id(5L).status("EXECUTED").resultContent("sent").build());
        assertEquals("sent", service.approve(5L).content());
        verifyNoInteractions(store, registry);
    }
    @Test void reconciliationRequiresEvidenceAndNeverExecutes() {
        assertThrows(IllegalArgumentException.class, () -> service.reconcile(5L, "old", "EXECUTED", "sent", ""));
        assertFalse(service.reconcile(5L, "old", "NOT_EXECUTED", null, "verified remote records"));
        verify(store).settle(5L, "old", "UNCERTAIN", "PENDING", null, "owner reconciliation: verified remote records");
        verifyNoInteractions(registry);
    }
    @Test void failedEventRemainsPendingForReplay() {
        when(mapper.selectById(5L)).thenReturn(PendingToolCall.builder().id(5L).status("EXECUTED").auditId(21L).executionToken("attempt").build());
        doThrow(new RuntimeException("listener down")).when(events).publishEvent(any(ToolApprovalDecisionEvent.class));
        service.publishStoredDecision(5L);
        verify(mapper, never()).markDelivered(anyLong(), anyString(), anyString());
        doNothing().when(events).publishEvent(any(ToolApprovalDecisionEvent.class));
        service.publishStoredDecision(5L);
        verify(mapper).markDelivered(5L, "EXECUTED", "attempt");
    }
    @Test void missingApprovalReturnsError() { assertFalse(service.approve(7L).success()); }
    @Test void rejectUsesConditionalStore() {
        when(mapper.selectById(5L)).thenReturn(PendingToolCall.builder().id(5L).status("PENDING").build());
        when(store.settle(eq(5L), isNull(), eq("PENDING"), eq("REJECTED"), isNull(), anyString())).thenReturn(true);
        assertTrue(service.reject(5L));
        verifyNoInteractions(registry);
    }
}
