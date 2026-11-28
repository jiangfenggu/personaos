package com.personaos.cognition;

import com.personaos.memory.ProceduralMemoryService;
import com.personaos.model.IncomingMessage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CognitionEngineTest {

    private final ProceduralMemoryService proceduralMemoryService = mock(ProceduralMemoryService.class);
    private final ValueScoringService valueScoringService = mock(ValueScoringService.class);
    private final CognitionEngine cognitionEngine =
            new CognitionEngine(proceduralMemoryService, valueScoringService);

    @Test
    void financialKeywordSuspendsForOwnerReview() {
        IncomingMessage message = IncomingMessage.builder()
                .fromId("friend_001")
                .fromName("friend")
                .content("请帮我支付100元")
                .isGroup(false)
                .build();

        CognitionEngine.Decision decision = cognitionEngine.decide(message, "owner");

        assertTrue(decision.isSuspended());
    }

    @Test
    void lowValueScoreRejectsNormalMessageInPhaseTwo() {
        IncomingMessage message = IncomingMessage.builder()
                .fromId("friend_001")
                .fromName("friend")
                .content("在吗")
                .isGroup(false)
                .build();
        when(valueScoringService.score(any()))
                .thenReturn(new ValueScoringService.ValueScore(0.1, false, "score<threshold"));

        CognitionEngine.Decision decision = cognitionEngine.decide(message, "owner");

        assertTrue(decision.isRejected());
    }
}
