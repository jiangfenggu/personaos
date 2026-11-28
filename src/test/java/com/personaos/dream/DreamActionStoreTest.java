package com.personaos.dream;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 覆盖终态守卫、动作领取及旧尝试回填，真实事务与 SQL 另有 PostgreSQL 用例。 */
class DreamActionStoreTest {
    private final DreamInsightMapper mapper = mock(DreamInsightMapper.class);
    private final DreamActionExecutor executor = mock(DreamActionExecutor.class);
    private final DreamActionStore store = new DreamActionStore(mapper, executor);

    @BeforeAll
    static void metadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "dream-test"), DreamInsight.class);
    }

    @Test
    void sameDecisionIsIdempotentAndOppositeTerminalDecisionConflicts() {
        var insight = attempt(); when(mapper.selectOne(any())).thenReturn(insight);
        assertFalse(store.review(1L, DreamReviewStatus.APPROVED).changed());
        assertThrows(DreamReviewConflictException.class, () -> store.review(1L, DreamReviewStatus.REJECTED));
        verify(mapper, never()).update(isNull(), any()); verifyNoInteractions(executor);
    }

    @Test
    void pendingApprovalPersistsActionAndDecisionTogether() {
        var pending = attempt(); pending.setReviewStatus("PENDING_REVIEW");
        when(mapper.selectOne(any())).thenReturn(pending); when(mapper.selectById(1L)).thenReturn(attempt());
        when(mapper.update(isNull(), any())).thenReturn(1);
        assertTrue(store.review(1L, DreamReviewStatus.APPROVED).changed());
        verify(mapper).update(isNull(), any()); verifyNoInteractions(executor);
    }

    @Test
    void liveAttemptCannotBeClaimedOrExplicitlyRetried() {
        when(mapper.selectOne(any())).thenReturn(attempt());
        assertNull(store.claim(1L)); assertFalse(store.retry(1L));
        verify(mapper, never()).update(isNull(), any());
    }

    @Test
    void expiredAttemptCanBeReclaimedWithNewToken() {
        var expired = attempt(); expired.setActionDeadline(LocalDateTime.now().minusMinutes(1));
        when(mapper.selectOne(any())).thenReturn(expired); when(mapper.selectById(1L)).thenReturn(attempt());
        assertNotNull(store.claim(1L)); verify(mapper).update(isNull(), any());
    }

    @Test
    void staleOrExpiredCompletionCannotWriteOrCreateCandidate() {
        var old = attempt(); old.setActionToken("old");
        var current = attempt(); when(mapper.selectOne(any())).thenReturn(current);
        assertFalse(store.complete(old, DreamActionExecutor.ActionResult.noop("old")));
        assertFalse(store.executeCandidate(old));
        current.setActionDeadline(LocalDateTime.now().minusSeconds(1));
        assertFalse(store.complete(current, DreamActionExecutor.ActionResult.noop("expired")));
        verify(mapper, never()).update(isNull(), any()); verifyNoInteractions(executor);
    }

    @Test
    void candidateDatabaseFailureEscapesStoreSoTransactionRollsBack() {
        when(mapper.selectOne(any())).thenReturn(attempt());
        when(executor.execute(any())).thenThrow(new org.springframework.dao.DataIntegrityViolationException("fail"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> store.executeCandidate(attempt()));
        verify(mapper, never()).update(isNull(), any());
    }

    private DreamInsight attempt() {
        return DreamInsight.builder().id(1L).reviewStatus("APPROVED").actionStatus("RUNNING")
                .actionToken("current").actionDeadline(LocalDateTime.now().plusMinutes(5)).build();
    }
}
