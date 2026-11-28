package com.personaos.memory.longterm.service;

import com.personaos.config.PersonaProperties;
import com.personaos.memory.longterm.extractor.ExplicitFactExtractor;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Extraction and optional enrichment surround, rather than join, the atomic fact store. */
class LongTermMemoryServiceTest {
    private final MemoryItemMapper items=mock(MemoryItemMapper.class);
    private final MemorySubjectResolver resolver=mock(MemorySubjectResolver.class);
    private final MemoryProfileProjector profiles=mock(MemoryProfileProjector.class);
    private final MemoryRecallLogStore recalls=mock(MemoryRecallLogStore.class);
    private final MemoryFactStore facts=mock(MemoryFactStore.class);
    private final MemorySubject subject=new MemorySubject("owner","CONTACT","WECHAT:friend");
    private final LongTermMemoryService service=new LongTermMemoryService(items,new ExplicitFactExtractor(),resolver,
            profiles,new SensitiveMemoryFilter(),recalls,facts);

    @Test void newObservationCommitsBeforeEnrichment() {
        var message=message("以后回复我简短一点");
        when(resolver.resolve(message)).thenReturn(subject);
        when(facts.remember(eq(subject),eq(message),eq(100L),anyList(),anyString())).thenReturn(true);
        service.rememberUserMessage(message,100L);
        var order=inOrder(facts,profiles);
        order.verify(facts).remember(subject,message,100L,List.of("以后回复我简短一点"),"以后回复我简短一点");
        order.verify(profiles).enrichProfile(subject,message);
    }

    @Test void repeatedObservationDoesNotAnalyzeAgain() {
        var message=message("记住少寒暄");
        when(resolver.resolve(message)).thenReturn(subject);
        service.rememberUserMessage(message,100L);
        verify(facts).remember(eq(subject),eq(message),eq(100L),anyList(),anyString());
        verifyNoInteractions(profiles);
    }

    @Test void optionalAnalysisFailureDoesNotRejectAcceptedFacts() {
        var message=message("记住少寒暄");
        when(resolver.resolve(message)).thenReturn(subject);
        when(facts.remember(any(),any(),any(),anyList(),anyString())).thenReturn(true);
        doThrow(new IllegalStateException("offline")).when(profiles).enrichProfile(any(),any());
        assertDoesNotThrow(()->service.rememberUserMessage(message,100L));
    }

    @Test void noFactsOrSensitiveFactsNeverReachPersistence() {
        var ordinary=message("今天还不错");
        var sensitive=message("记住我的密码是 abc123");
        when(resolver.resolve(any())).thenReturn(subject);
        service.rememberUserMessage(ordinary,100L);
        service.rememberUserMessage(sensitive,101L);
        verifyNoInteractions(facts,profiles);
    }

    @Test void recallStillRecordsAuditAndAccess() {
        var message=message("hello");
        when(resolver.resolve(message)).thenReturn(subject);
        when(profiles.buildRecallContext(subject,5)).thenReturn(new MemoryProfileProjector.RecallContext("context",List.of(1L)));
        assertEquals("context",service.buildContextForMessage(message,5,"task"));
        verify(recalls).record("task",subject,message,List.of(1L),"context");
        verify(items).recordAccess(eq(List.of(1L)),any());
    }

    private IncomingMessage message(String content) {
        return IncomingMessage.builder().channel("WECHAT").fromId("friend").fromName("friend").content(content).build();
    }
}
