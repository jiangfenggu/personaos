package com.personaos.memory.longterm.service;

import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContactProfileAnalyzerTest {

    private final ProfessionalPersonalityClient professionalPersonalityClient =
            mock(ProfessionalPersonalityClient.class);
    private final ContactProfileAnalyzer analyzer = new ContactProfileAnalyzer(professionalPersonalityClient);

    @Test
    void buildsSimpleContactProfileFromFacts() {
        when(professionalPersonalityClient.analyze(anyString(), anyString(), anyList(), any()))
                .thenReturn(Map.of());

        Map<String, Object> profile = analyzer.analyze(
                new MemorySubject("owner", "CONTACT", "WECHAT:friend"),
                message("我最近在研究AI，回复请直接说结论"),
                List.of("以后回复我简短一点", "我喜欢直接说结论", "不要废话")
        );

        assertTrue(profile.containsKey("who"));
        assertTrue(((List<?>) profile.get("interests")).contains("AI"));
        assertTrue(((List<?>) profile.get("likes")).contains("以后回复我简短一点"));
        assertTrue(((List<?>) profile.get("dislikes")).contains("不要废话"));
        assertEquals("可能偏目标导向，重视效率",
                ((Map<?, ?>) profile.get("personalityHint")).get("summary"));
        assertTrue(((List<?>) profile.get("replyAdvice")).contains("回复控制在一到两句"));
    }

    @Test
    void includesExternalPersonalityWhenConfiguredClientReturnsResult() {
        when(professionalPersonalityClient.analyze(anyString(), anyString(), anyList(), anyString()))
                .thenReturn(Map.of("provider", "custom", "raw", Map.of("bigFive", "sample")));

        Map<String, Object> profile = analyzer.analyze(
                new MemorySubject("owner", "CONTACT", "WECHAT:friend"),
                message("hello"),
                List.of("我喜欢直接说结论")
        );

        assertTrue(profile.containsKey("externalPersonality"));
    }

    private IncomingMessage message(String content) {
        return IncomingMessage.builder()
                .channel("WECHAT")
                .fromId("friend")
                .fromName("friend")
                .content(content)
                .build();
    }
}
