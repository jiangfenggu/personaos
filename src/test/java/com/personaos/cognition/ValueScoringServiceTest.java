package com.personaos.cognition;

import com.personaos.ai.AiChatResult;
import com.personaos.ai.AiRouterService;
import com.personaos.config.CognitionProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ValueScoringServiceTest {

    private final AiRouterService router = mock(AiRouterService.class);
    private final CognitionProperties properties = new CognitionProperties();
    private final ValueScoringService service = new ValueScoringService(router, properties);

    @Test
    void disabledScoringPassesThroughWithoutCallingAi() {
        // 默认 enabled=false
        ValueScoringService.ValueScore score = service.score(ctx("hello"));

        assertTrue(score.passed());
        verifyNoInteractions(router);
    }

    @Test
    void highScorePasses() {
        properties.getValueScoring().setEnabled(true);
        properties.getValueScoring().setThreshold(0.5);
        when(router.chat(any(), any(), any())).thenReturn(AiChatResult.ok("0.9", "DEEPSEEK_DEFAULT"));

        ValueScoringService.ValueScore score = service.score(ctx("重要请求"));

        assertTrue(score.passed());
    }

    @Test
    void lowScoreRejects() {
        properties.getValueScoring().setEnabled(true);
        properties.getValueScoring().setThreshold(0.5);
        when(router.chat(any(), any(), any())).thenReturn(AiChatResult.ok("评分: 0.2", "DEEPSEEK_DEFAULT"));

        ValueScoringService.ValueScore score = service.score(ctx("无意义刷屏"));

        assertFalse(score.passed());
    }

    @Test
    void providerFailureFailsOpen() {
        properties.getValueScoring().setEnabled(true);
        when(router.chat(any(), any(), any())).thenThrow(new RuntimeException("provider down"));

        ValueScoringService.ValueScore score = service.score(ctx("x"));

        assertTrue(score.passed()); // fail-open：评分服务故障不应丢弃正常消息
    }

    @Test
    void ollamaProviderRoutesToLocal() {
        properties.getValueScoring().setEnabled(true);
        properties.getValueScoring().setProvider("ollama");
        when(router.chat(eq(AiRouterService.ROUTE_OLLAMA_LOCAL), any(), any()))
                .thenReturn(AiChatResult.ok("0.8", "OLLAMA_LOCAL"));

        ValueScoringService.ValueScore score = service.score(ctx("test"));

        assertTrue(score.passed());
        verify(router).chat(eq(AiRouterService.ROUTE_OLLAMA_LOCAL), any(), any());
    }

    @Test
    void promptContainsConfiguredValueWeights() {
        properties.getValueScoring().setEnabled(true);
        properties.getValueScoring().getWeights().setPrivacyProtection(0.97);
        properties.getValueScoring().getWeights().setSocialMaintenance(0.81);
        properties.getValueScoring().getWeights().setMonetizationEfficiency(0.72);
        when(router.chat(any(), any(), any())).thenReturn(AiChatResult.ok("0.8", "DEEPSEEK_DEFAULT"));

        ValueScoringService.ValueScore score = service.score(ctx("帮我判断这个内容要不要发布"));

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(router).chat(any(), any(), promptCaptor.capture());
        String prompt = promptCaptor.getValue();
        assertTrue(score.passed());
        assertTrue(prompt.contains("价值权重向量"));
        assertTrue(prompt.contains("privacyProtection: 0.97"));
        assertTrue(prompt.contains("socialMaintenance: 0.81"));
        assertTrue(prompt.contains("monetizationEfficiency: 0.72"));
        assertTrue(prompt.contains("不能跳过安全审批"));
    }

    private DecisionContext ctx(String content) {
        return DecisionContext.builder()
                .fromId("f")
                .fromName("n")
                .trustLevel("FRIEND")
                .group(false)
                .contentLower(content)
                .taskType("SOCIAL_REPLY")
                .build();
    }
}
