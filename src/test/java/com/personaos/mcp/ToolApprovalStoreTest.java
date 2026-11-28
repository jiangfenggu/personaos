package com.personaos.mcp;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Verifies state policy and canonical identity independently from orchestration. */
class ToolApprovalStoreTest {
    private final PendingToolCallMapper mapper = mock(PendingToolCallMapper.class);
    private final ToolApprovalStore store = new ToolApprovalStore(mapper);
    @Test void canonicalArgumentsRejectAmbiguousJson() {
        assertEquals("{\"a\":1,\"b\":2}", McpArguments.canonical("{\"b\":2,\"a\":1}"));
        assertThrows(IllegalArgumentException.class, () -> McpArguments.canonical("{} {}"));
        assertThrows(IllegalArgumentException.class, () -> McpArguments.canonical("{\"a\":1,\"a\":2}"));
        assertThrows(IllegalArgumentException.class, () -> McpArguments.canonical("[]"));
    }
    @Test void reusedKeyCannotChangeApprovedArguments() {
        var candidate = PendingToolCall.builder().requestKey("key").toolName("write").argumentsJson("{}").build();
        when(mapper.findByRequestKey("key")).thenReturn(PendingToolCall.builder().toolName("other").argumentsJson("{}").build());
        assertThrows(IllegalArgumentException.class, () -> store.request(candidate));
    }
    @Test void executingCanNeverReopenAutomatically() {
        assertThrows(IllegalArgumentException.class, () -> store.settle(1L, "t", "EXECUTING", "PENDING", null, "retry"));
        verifyNoInteractions(mapper);
    }
    @Test void lostClaimDoesNotWriteHistory() {
        assertFalse(store.reserve(1L, "t", java.time.LocalDateTime.now()));
        verify(mapper, never()).recordTransition(any(), any(), any(), any(), any());
    }
    @Test void expiryDistinguishesPreparationFromDispatch() {
        store.expire(PendingToolCall.builder().id(1L).status("PREPARING").executionToken("a").build());
        store.expire(PendingToolCall.builder().id(2L).status("EXECUTING").executionToken("b").build());
        verify(mapper).transition(eq(1L), eq("a"), eq("PREPARING"), eq("PENDING"), isNull(), anyString(), eq(false), eq(true), any());
        verify(mapper).transition(eq(2L), eq("b"), eq("EXECUTING"), eq("UNCERTAIN"), isNull(), anyString(), eq(false), eq(true), any());
    }
}
