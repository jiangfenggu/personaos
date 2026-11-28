package com.personaos.memory.longterm.service;

import com.personaos.memory.ProceduralMemory;
import com.personaos.memory.ProceduralMemoryMapper;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.model.HypothesisRule;
import com.personaos.memory.longterm.model.MemoryItem;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RuleActivationService} 单元测试。
 *
 * <p>验证三类候选的"确认后生效"分派各自产生真实行为改变，以及生效失败被隔离。</p>
 */
class RuleActivationServiceTest {

    @org.junit.jupiter.api.BeforeEach
    void sourceHintUsesCurrentFixture() {
        when(memoryItemMapper.selectById(org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call->memoryItemMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<MemoryItem>()));
    }

    @Test
    void changedFactCannotBecomeOwnerConfirmed() {
        var source = MemoryItem.builder().id(11L).ownerId("owner").status("ACTIVE")
                .subjectType("CONTACT").subjectId("alice").content("changed fact").build();
        when(memoryItemMapper.selectOne(any())).thenReturn(source);
        var rule = HypothesisRule.builder().id(1L).status("APPROVED").ruleType("FACT_PATTERN")
                .ownerId("owner").evidenceMemoryIds("11")
                .conditionJson(Map.of("subjectType", "CONTACT", "subjectId", "alice"))
                .actionJson(Map.of("kind", "ADOPT_FACT", "fact", "original fact")).build();
        assertFalse(service.activate(rule).success());
        source.setContent("original fact"); source.setOwnerId("other-owner");
        assertFalse(service.activate(rule).success());
        source.setOwnerId("owner"); source.setStatus("DELETED");
        assertFalse(service.activate(rule).success());
        verify(memoryItemMapper, never()).updateById(any(MemoryItem.class));
    }

    @Test
    void changedPathCannotBeReplacedWithCurrentBest() {
        var rule = HypothesisRule.builder().id(2L).status("APPROVED").ruleType("PROCEDURAL_PATH")
                .conditionJson(Map.of("taskType", "CONTENT_PRODUCTION"))
                .actionJson(Map.of("kind", "REUSE_PATH", "proceduralMemoryId", 3L, "executionPath", "[\"approved\"]")).build();
        when(proceduralMemoryMapper.selectOne(any())).thenReturn(ProceduralMemory.builder()
                .id(3L).taskType("CONTENT_PRODUCTION").success(true).executionPath("[\"different\"]").build());
        assertFalse(service.activate(rule).success());
        verify(proceduralMemoryMapper, never()).findTopSuccessPathByTaskType(any());
        verify(proceduralMemoryMapper, never()).updateById(any(ProceduralMemory.class));
    }

    @Test
    void legacyCandidateMatchesOnlyStoredPathAndNeverLowersConfidence() {
        var rule = HypothesisRule.builder().id(2L).status("APPROVED").ruleType("PROCEDURAL_PATH")
                .conditionJson(Map.of("taskType", "CONTENT_PRODUCTION"))
                .actionJson(Map.of("kind", "REUSE_PATH", "executionPath", "[\"approved\"]")).build();
        var source = ProceduralMemory.builder().id(3L).taskType("CONTENT_PRODUCTION").success(true)
                .confidenceScore(1.0).executionPath("[ \"approved\" ]").build();
        when(proceduralMemoryMapper.selectOne(any())).thenReturn(source);
        when(proceduralMemoryMapper.updateById(any(ProceduralMemory.class))).thenReturn(1);
        assertTrue(service.activate(rule).success());
        assertEquals(1.0, source.getConfidenceScore());
    }

    private final MemoryItemMapper memoryItemMapper = mock(MemoryItemMapper.class);
    private final ProceduralMemoryMapper proceduralMemoryMapper = mock(ProceduralMemoryMapper.class);
    private final MemoryProfileProjector profileProjector=mock(MemoryProfileProjector.class);
    private final RuleActivationService service = new RuleActivationService(memoryItemMapper, proceduralMemoryMapper, profileProjector);

    @Test
    void unapprovedCandidateCannotActivate() {
        var rule = HypothesisRule.builder().id(8L).status("PENDING_REVIEW").ruleType("FACT_PATTERN").evidenceMemoryIds("11").build();
        assertFalse(service.activate(rule).success());
        org.mockito.Mockito.verifyNoInteractions(memoryItemMapper, proceduralMemoryMapper);
    }

    @Test
    void databaseFailurePropagatesForTransactionRollback() {
        var rule = HypothesisRule.builder().id(8L).status("APPROVED").ruleType("FACT_PATTERN").evidenceMemoryIds("11").build();
        when(memoryItemMapper.selectOne(any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("offline"));
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataAccessException.class, () -> service.activate(rule));
    }

    @Test
    void activateFactPromotesSourceMemoryToConfirmed() {
        MemoryItem item = MemoryItem.builder().id(11L).confidenceScore(0.9).status("ACTIVE").ownerId("owner").subjectType("CONTACT").subjectId("alice").content("short replies").build();
        when(memoryItemMapper.selectOne(any())).thenReturn(item);
        when(memoryItemMapper.confirmFact(11L,1L,1.0)).thenReturn(1);
        HypothesisRule rule = HypothesisRule.builder().status("APPROVED")
                .id(1L).ruleType("FACT_PATTERN").evidenceMemoryIds("11").ownerId("owner")
                .conditionJson(Map.of("subjectType", "CONTACT", "subjectId", "alice"))
                .actionJson(Map.of("kind", "ADOPT_FACT", "fact", "short replies")).build();

        RuleActivationService.ActivationResult result = service.activate(rule);

        assertTrue(result.success());
        var order=org.mockito.Mockito.inOrder(memoryItemMapper);
        order.verify(memoryItemMapper).lockSubject("owner","CONTACT","alice");
        order.verify(memoryItemMapper).confirmFact(11L,1L,1.0);
    }

    @Test
    void activateFactFailsGracefullyWhenSourceMemoryMissing() {
        when(memoryItemMapper.selectOne(any())).thenReturn(null);
        HypothesisRule rule = HypothesisRule.builder().status("APPROVED")
                .id(1L).ruleType("FACT_PATTERN").evidenceMemoryIds("99").build();

        RuleActivationService.ActivationResult result = service.activate(rule);

        // 来源记忆不存在：不生效，但不抛异常（失败隔离）。
        assertFalse(result.success());
        verify(memoryItemMapper, never()).updateById(any(MemoryItem.class));
    }

    @Test
    void failureAfterConfirmationEscapesToRollbackTheWholeReview() {
        var item=MemoryItem.builder().id(11L).ownerId("owner").subjectType("CONTACT").subjectId("alice").status("ACTIVE").content("fact").build();
        when(memoryItemMapper.selectOne(any())).thenReturn(item);
        when(memoryItemMapper.confirmFact(11L,1L,1.0)).thenReturn(1);
        org.mockito.Mockito.doThrow(new IllegalStateException("projection failed")).when(profileProjector).refreshAfterMutation(item);
        var rule=HypothesisRule.builder().id(1L).status("APPROVED").ruleType("FACT_PATTERN").ownerId("owner").evidenceMemoryIds("11")
                .conditionJson(Map.of("subjectType","CONTACT","subjectId","alice")).actionJson(Map.of("kind","ADOPT_FACT","fact","fact")).build();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,()->service.activate(rule));
    }

    @Test
    void activateProceduralPromotesBestPathConfidence() {
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("taskType", "CONTENT_PRODUCTION");
        ProceduralMemory best = ProceduralMemory.builder()
                .id(3L).taskType("CONTENT_PRODUCTION").executionPath("[\"approved\"]").success(true).confidenceScore(0.85).build();
        when(proceduralMemoryMapper.selectOne(any())).thenReturn(best);
        when(proceduralMemoryMapper.updateById(any(ProceduralMemory.class))).thenReturn(1);
        HypothesisRule rule = HypothesisRule.builder().status("APPROVED")
                .id(2L).ruleType("PROCEDURAL_PATH").conditionJson(condition)
                .actionJson(Map.of("kind", "REUSE_PATH", "proceduralMemoryId", 3L, "executionPath", "[\"approved\"]")).build();

        RuleActivationService.ActivationResult result = service.activate(rule);

        assertTrue(result.success());
        ArgumentCaptor<ProceduralMemory> captor = ArgumentCaptor.forClass(ProceduralMemory.class);
        verify(proceduralMemoryMapper).updateById(captor.capture());
        // 置信度提升到高位，findBestPath 会优先复用。
        assertEquals(0.99, captor.getValue().getConfidenceScore());
    }

    @Test
    void activateDreamRecordsWithoutMutatingData() {
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("action", "review_contact_profile");
        HypothesisRule rule = HypothesisRule.builder().status("APPROVED")
                .id(4L).ruleType("DREAM_INSIGHT").conditionJson(condition).build();

        RuleActivationService.ActivationResult result = service.activate(rule);

        // 做梦跟进只记录留痕，不改任何数据表。
        assertTrue(result.success());
        verify(memoryItemMapper, never()).updateById(any(MemoryItem.class));
        verify(proceduralMemoryMapper, never()).updateById(any(ProceduralMemory.class));
    }

    @Test
    void activateUnknownTypeDoesNotActivate() {
        HypothesisRule rule = HypothesisRule.builder().status("APPROVED").id(5L).ruleType("SOMETHING_ELSE").build();

        RuleActivationService.ActivationResult result = service.activate(rule);

        assertFalse(result.success());
    }
}
