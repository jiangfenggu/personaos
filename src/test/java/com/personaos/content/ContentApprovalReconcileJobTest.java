package com.personaos.content;

import com.personaos.mcp.PendingToolCall;
import com.personaos.mcp.PendingToolCallMapper;
import com.personaos.mcp.ToolApprovalDecisionEvent;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 对账只重放数据库结果，单条失败不能阻塞其他审批。 */
class ContentApprovalReconcileJobTest {
    @Test
    void failedRecordDoesNotPreventLaterDecisionDelivery() {
        var mapper = mock(PendingToolCallMapper.class);
        var listener = mock(ContentToolApprovalListener.class);
        var first = PendingToolCall.builder().id(1L).taskId("t1").agentName("content")
                .toolName("video").status("EXECUTED").resultContent("asset").build();
        var second = PendingToolCall.builder().id(2L).taskId("t2").agentName("content")
                .toolName("publish").status("REJECTED").build();
        when(mapper.findContentDecisionsToReconcile()).thenReturn(List.of(first, second));
        doThrow(new IllegalStateException("temporary failure")).when(listener)
                .onToolApprovalDecision(argThat(event -> event.pendingId() == 1L));
        new ContentApprovalReconcileJob(mapper, listener).reconcile();
        verify(listener).onToolApprovalDecision(new ToolApprovalDecisionEvent(
                2L, "publish", "t2", "content", "REJECTED", false, null));
    }
}
