package com.personaos.dream;

import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 审核重复请求只读持久结果；恢复和显式重试均经同一领取契约。 */
class DreamInsightServiceTest {
    private final DreamInsightMapper mapper = mock(DreamInsightMapper.class);
    private final DreamInputCollector collector = mock(DreamInputCollector.class);
    private final DreamEngine engine = mock(DreamEngine.class);
    private final DreamActionExecutor executor = mock(DreamActionExecutor.class);
    private final DreamActionStore store = mock(DreamActionStore.class);
    private final DreamInsightService service = new DreamInsightService(mapper, collector, engine, executor, store);

    @Test
    void generationUsesAtomicInsertAndReturnsOnlyCreatedInsights() {
        var now = LocalDateTime.now();
        var input = new DreamInput(now.minusHours(24), now, List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        var first = insight(); var duplicate = insight(); duplicate.setSummary("other");
        when(collector.collect(any(), any())).thenReturn(input);
        when(engine.analyze(input)).thenReturn(List.of(first, duplicate));
        when(mapper.insertPending(first)).thenReturn(1);
        assertEquals(List.of(first), service.runDream(now.minusHours(24), now));
        verify(mapper, never()).selectCount(any());
    }

    @Test
    void repeatedApprovalReturnsStoredFailureWithoutExecutingAgain() {
        var insight = insight(); insight.setActionStatus("FAILED"); insight.setActionOutcome("FAILED");
        when(store.review(7L, DreamReviewStatus.APPROVED)).thenReturn(new DreamActionStore.Review(insight, false));
        when(store.get(7L)).thenReturn(insight);
        assertEquals("FAILED", service.approve(7L).actionResult().outcome());
        verify(store, never()).claim(any()); verifyNoInteractions(executor);
    }

    @Test
    void firstApprovalCreatesCandidateThroughTransactionalStore() {
        var insight = insight();
        when(store.review(7L, DreamReviewStatus.APPROVED)).thenReturn(new DreamActionStore.Review(insight, true));
        when(store.claim(7L)).thenReturn(insight);
        when(store.get(7L)).thenReturn(insight);
        service.approve(7L);
        verify(store).executeCandidate(insight); verifyNoInteractions(executor);
    }

    @Test
    void safeCompensationRunsOutsideCandidateTransaction() {
        var insight = insight(); insight.setProposedAction(Map.of("action", "review_pending_draft"));
        when(store.claim(7L)).thenReturn(insight);
        var result = DreamActionExecutor.ActionResult.autoExecuted("done", 2);
        when(executor.execute(insight)).thenReturn(result);
        service.executePending(7L);
        verify(store).complete(insight, result); verify(store, never()).executeCandidate(any());
    }

    @Test
    void rolledBackCandidateFailureIsRecordedInSeparateTransaction() {
        var insight = insight(); when(store.claim(7L)).thenReturn(insight);
        when(store.executeCandidate(insight)).thenThrow(new org.springframework.dao.DataIntegrityViolationException("failure"));
        service.executePending(7L);
        verify(store).complete(eq(insight), argThat(result -> "FAILED".equals(result.outcome())));
    }

    @Test
    void duplicateRetryDoesNotLaunchAnActiveOrCompletedAttempt() {
        when(store.retry(7L)).thenReturn(false); when(store.get(7L)).thenReturn(insight());
        service.retryAction(7L); verify(store, never()).claim(any());
    }

    private DreamInsight insight() {
        return DreamInsight.builder().id(7L).insightType("TASK_FAILURE_PATTERN").summary("summary")
                .proposedAction(Map.of("action", "review")).reviewStatus("APPROVED").actionStatus("PENDING")
                .createdAt(LocalDateTime.now()).build();
    }
}
