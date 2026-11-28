package com.personaos.memory.longterm.service;

import com.personaos.memory.ProceduralMemory;
import com.personaos.memory.ProceduralMemoryMapper;
import com.personaos.memory.longterm.mapper.HypothesisRuleMapper;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.model.HypothesisRule;
import com.personaos.memory.longterm.model.MemoryItem;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HypothesisRuleServiceTest {

    private final HypothesisRuleMapper hypothesisRuleMapper = mock(HypothesisRuleMapper.class);
    private final MemoryItemMapper memoryItemMapper = mock(MemoryItemMapper.class);
    private final ProceduralMemoryMapper proceduralMemoryMapper = mock(ProceduralMemoryMapper.class);
    private final RuleActivationService ruleActivationService = mock(RuleActivationService.class);
    private final HypothesisRuleService service = new HypothesisRuleService(
            hypothesisRuleMapper, memoryItemMapper, proceduralMemoryMapper, ruleActivationService);

    @Test
    void duplicateApprovalDoesNotActivateTwice() {
        var rule = HypothesisRule.builder().id(8L).status("ACTIVATED").build();
        when(hypothesisRuleMapper.selectOne(any())).thenReturn(rule);
        assertEquals(rule, service.review(8L, "APPROVED"));
        verify(ruleActivationService, never()).activate(any());
        verify(hypothesisRuleMapper, never()).updateById(any(HypothesisRule.class));
    }

    @Test
    void cannotRejectAnAlreadyActivatedRuleOrApproveARejectedRule() {
        when(hypothesisRuleMapper.selectOne(any())).thenReturn(
            HypothesisRule.builder().id(8L).status("ACTIVATED").build(),
            HypothesisRule.builder().id(8L).status("REJECTED").build());
        assertThrows(IllegalArgumentException.class, () -> service.review(8L, "REJECTED"));
        assertThrows(IllegalArgumentException.class, () -> service.review(8L, "APPROVED"));
        verify(ruleActivationService, never()).activate(any());
    }

    @Test
    void approvedButInactiveRuleCanRetryActivation() {
        var rule = HypothesisRule.builder().id(8L).status("APPROVED").build();
        when(hypothesisRuleMapper.selectOne(any())).thenReturn(rule);
        when(ruleActivationService.activate(rule)).thenAnswer(invocation -> {
            assertEquals("APPROVED", rule.getStatus());
            return new RuleActivationService.ActivationResult(true, "done");
        });
        assertEquals("ACTIVATED", service.review(8L, "APPROVED").getStatus());
    }

    @Test
    void proposesFactCandidateAsPendingReview() {
        MemoryItem stable = MemoryItem.builder()
                .id(11L)
                .ownerId("owner")
                .subjectType("CONTACT")
                .subjectId("contact:alice")
                .content("回复我都简短一点")
                .confidenceScore(0.95)
                .sourceCount(4)
                .status("ACTIVE")
                .build();
        when(memoryItemMapper.selectList(any())).thenReturn(List.of(stable));
        when(proceduralMemoryMapper.selectList(any())).thenReturn(List.of());
        when(hypothesisRuleMapper.selectOne(any())).thenReturn(null);

        List<HypothesisRuleService.Proposal> proposals = service.proposeFromMemory(0.90, 3, 2000);

        assertEquals(1, proposals.size());
        ArgumentCaptor<HypothesisRule> captor = ArgumentCaptor.forClass(HypothesisRule.class);
        verify(hypothesisRuleMapper).insert(captor.capture());
        HypothesisRule created = captor.getValue();
        // 候选必须是待确认，绝不自动生效。
        assertEquals("PENDING_REVIEW", created.getStatus());
        assertEquals("FACT_PATTERN", created.getRuleType());
    }

    @Test
    void skipsFactCandidateWhenAlreadyExists() {
        MemoryItem stable = MemoryItem.builder()
                .id(11L)
                .ownerId("owner")
                .subjectType("CONTACT")
                .subjectId("contact:alice")
                .content("回复我都简短一点")
                .confidenceScore(0.95)
                .sourceCount(4)
                .status("ACTIVE")
                .build();
        when(memoryItemMapper.selectList(any())).thenReturn(List.of(stable));
        when(proceduralMemoryMapper.selectList(any())).thenReturn(List.of());
        // 已存在同 owner + ruleType + conditionKey 的候选。
        when(hypothesisRuleMapper.selectOne(any())).thenReturn(new HypothesisRule());

        List<HypothesisRuleService.Proposal> proposals = service.proposeFromMemory(0.90, 3, 2000);

        assertTrue(proposals.isEmpty());
        verify(hypothesisRuleMapper, never()).insert(any(HypothesisRule.class));
    }

    @Test
    void proposesProceduralCandidateFromSuccessfulPath() {
        ProceduralMemory path = ProceduralMemory.builder()
                .id(3L)
                .taskType("CONTENT_PRODUCTION")
                .taskGoalSummary("产出短视频脚本")
                .executionPath("[\"draft\",\"video\",\"publish\"]")
                .success(true)
                .confidenceScore(0.9)
                .build();
        when(memoryItemMapper.selectList(any())).thenReturn(List.of());
        when(proceduralMemoryMapper.selectList(any())).thenReturn(List.of(path));
        when(hypothesisRuleMapper.selectOne(any())).thenReturn(null);

        List<HypothesisRuleService.Proposal> proposals = service.proposeFromMemory(0.90, 3, 2000);

        assertEquals(1, proposals.size());
        assertEquals("PROCEDURAL_PATH", proposals.get(0).ruleType());
        var created = ArgumentCaptor.forClass(HypothesisRule.class);
        verify(hypothesisRuleMapper).insert(created.capture());
        assertEquals(3L, created.getValue().getActionJson().get("proceduralMemoryId"));
    }

    @Test
    void reviewRejectsInvalidStatus() {
        assertThrows(IllegalArgumentException.class, () -> service.review(1L, "MAYBE"));
    }

    @Test
    void reviewRejectDoesNotActivate() {
        HypothesisRule rule = HypothesisRule.builder().id(6L).status("PENDING_REVIEW").build();
        when(hypothesisRuleMapper.selectOne(any())).thenReturn(rule);

        HypothesisRule reviewed = service.review(6L, "rejected");

        assertEquals("REJECTED", reviewed.getStatus());
        verify(ruleActivationService, never()).activate(any());
        verify(hypothesisRuleMapper).updateById(rule);
    }

    @Test
    void reviewApproveActivatesAndAdvancesToActivated() {
        HypothesisRule rule = HypothesisRule.builder().id(5L).status("PENDING_REVIEW").build();
        when(hypothesisRuleMapper.selectOne(any())).thenReturn(rule);
        when(ruleActivationService.activate(rule))
                .thenReturn(new RuleActivationService.ActivationResult(true, "已生效"));

        HypothesisRule reviewed = service.review(5L, "approved");

        // 确认后应真正激活，状态推进到 ACTIVATED（而非停在 APPROVED）。
        assertEquals("ACTIVATED", reviewed.getStatus());
        verify(ruleActivationService).activate(rule);
        verify(hypothesisRuleMapper).updateById(rule);
    }

    @Test
    void reviewApproveKeepsApprovedWhenActivationFails() {
        HypothesisRule rule = HypothesisRule.builder().id(7L).status("PENDING_REVIEW").build();
        when(hypothesisRuleMapper.selectOne(any())).thenReturn(rule);
        when(ruleActivationService.activate(rule))
                .thenReturn(new RuleActivationService.ActivationResult(false, "来源记忆不存在"));

        HypothesisRule reviewed = service.review(7L, "approved");

        // 生效失败不阻断确认：候选停在 APPROVED，可事后重试生效。
        assertEquals("APPROVED", reviewed.getStatus());
        verify(hypothesisRuleMapper).updateById(rule);
    }
}
