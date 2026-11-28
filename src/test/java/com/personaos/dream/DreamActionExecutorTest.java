package com.personaos.dream;

import com.personaos.approval.service.DraftService;
import com.personaos.memory.longterm.mapper.HypothesisRuleMapper;
import com.personaos.memory.longterm.model.HypothesisRule;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DreamActionExecutor} 单元测试。
 *
 * <p>验证做梦闭环的关键安全边界：只有 {@code review_pending_draft} 这类安全可逆动作才自动执行，
 * 其余一律转 {@code hypothesis_rule} 候选；动作执行失败必须被隔离，不抛给调用方。</p>
 */
class DreamActionExecutorTest {

    private final DraftService draftService = mock(DraftService.class);
    private final HypothesisRuleMapper hypothesisRuleMapper = mock(HypothesisRuleMapper.class);
    private final DreamActionExecutor executor = new DreamActionExecutor(draftService, hypothesisRuleMapper);

    DreamActionExecutorTest() {
        when(hypothesisRuleMapper.insertDreamCandidate(any())).thenReturn(1);
    }

    @Test
    void safeActionIsAutoExecutedAndNotTurnedIntoCandidate() {
        when(draftService.compensateExpiredDrafts()).thenReturn(3);
        DreamInsight insight = insight(DreamInsightType.DRAFT_APPROVAL_STUCK,
                Map.of("action", DreamActionExecutor.ACTION_REVIEW_PENDING_DRAFT, "target", "draft_message"));

        DreamActionExecutor.ActionResult result = executor.execute(insight);

        assertEquals("AUTO_EXECUTED", result.outcome());
        assertEquals(3, result.affected());
        verify(draftService).compensateExpiredDrafts();
        // 安全动作已自动执行，不应再落一条候选规则。
        verify(hypothesisRuleMapper, never()).insertDreamCandidate(any(HypothesisRule.class));
    }

    @Test
    void unsafeActionIsTurnedIntoHypothesisCandidate() {
        DreamInsight insight = insight(DreamInsightType.DRAFT_REJECTION_PATTERN,
                Map.of("action", "review_contact_profile", "target", "memory_profile"));

        DreamActionExecutor.ActionResult result = executor.execute(insight);

        assertEquals("CANDIDATE_CREATED", result.outcome());
        // 非安全动作绝不自动执行草稿补偿，而是落成待确认候选。
        verify(draftService, never()).compensateExpiredDrafts();
        verify(hypothesisRuleMapper).insertDreamCandidate(any(HypothesisRule.class));
    }

    @Test
    void successPatternIsTurnedIntoCandidateForSopDistillation() {
        DreamInsight insight = insight(DreamInsightType.TASK_SUCCESS_PATTERN,
                Map.of("action", "distill_success_sop", "target", "procedural_memory", "agentName", "content"));

        DreamActionExecutor.ActionResult result = executor.execute(insight);

        assertEquals("CANDIDATE_CREATED", result.outcome());
        ArgumentCaptor<HypothesisRule> captor = ArgumentCaptor.forClass(HypothesisRule.class);
        verify(hypothesisRuleMapper).insertDreamCandidate(captor.capture());
        assertEquals("PENDING_REVIEW", captor.getValue().getStatus());
    }

    @Test
    void autoExecutionFailureIsIsolatedNotThrown() {
        doThrow(new RuntimeException("db down")).when(draftService).compensateExpiredDrafts();
        DreamInsight insight = insight(DreamInsightType.DRAFT_APPROVAL_STUCK,
                Map.of("action", DreamActionExecutor.ACTION_REVIEW_PENDING_DRAFT));

        DreamActionExecutor.ActionResult result = executor.execute(insight);

        // 失败被隔离：返回 FAILED，而不是把异常抛给批准接口。
        assertEquals("FAILED", result.outcome());
        assertNull(result.hypothesisRuleId());
    }

    @Test
    void nullInsightIsNoop() {
        DreamActionExecutor.ActionResult result = executor.execute(null);
        assertEquals("NOOP", result.outcome());
        assertNotNull(result.detail());
    }

    @Test
    void duplicateCandidateReturnsOriginalId() {
        when(hypothesisRuleMapper.insertDreamCandidate(any())).thenReturn(0);
        when(hypothesisRuleMapper.selectOne(any())).thenReturn(HypothesisRule.builder().id(19L).build());
        var result = executor.execute(insight(DreamInsightType.TASK_SUCCESS_PATTERN, Map.of("action", "review")));
        assertEquals("CANDIDATE_CREATED", result.outcome());
        assertEquals(19L, result.hypothesisRuleId());
    }

    @Test
    void databaseFailureIsPropagatedForTransactionRollback() {
        when(hypothesisRuleMapper.insertDreamCandidate(any())).thenThrow(new org.springframework.dao.DataIntegrityViolationException("database error"));
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataAccessException.class,
                () -> executor.execute(insight(DreamInsightType.TASK_SUCCESS_PATTERN, Map.of("action", "review"))));
    }

    private DreamInsight insight(DreamInsightType type, Map<String, Object> proposedAction) {
        return DreamInsight.builder()
                .id(1L)
                .insightType(type.name())
                .sourceRefs(Map.of("from", "x", "to", "y"))
                .summary("测试洞察")
                .proposedAction(proposedAction)
                .confidence(0.7)
                .reviewStatus(DreamReviewStatus.APPROVED.name())
                .createdAt(LocalDateTime.now())
                .build();
    }
}
