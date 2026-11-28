package com.personaos.memory.longterm.service;

import com.personaos.config.MemoryProperties;
import com.personaos.memory.longterm.mapper.*;
import com.personaos.memory.longterm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Scan decisions feed a separate atomic cluster store; owner confirmation and scopes are preserved. */
class MemoryEvolutionServiceTest {
    private final MemoryItemMapper mapper=mock(MemoryItemMapper.class);
    private final MemoryEvidenceMapper evidence=mock(MemoryEvidenceMapper.class);
    private final MemoryEvolutionLogMapper logs=mock(MemoryEvolutionLogMapper.class);
    private final MemoryProfileProjector profiles=mock(MemoryProfileProjector.class);
    private final MemorySimilarityCalculator similarity=mock(MemorySimilarityCalculator.class);
    private final MemoryProperties properties=new MemoryProperties();
    private final MemoryEvolutionStore store=new MemoryEvolutionStore(mapper,evidence,logs,profiles);
    private final MemoryEvolutionService service=new MemoryEvolutionService(mapper,properties,logs,similarity,
            mock(HypothesisRuleService.class),store);

    @BeforeEach void setup() {
        when(mapper.changeStatus(anyLong(),anyString(),any())).thenReturn(1);
        when(mapper.mergeMetadata(anyLong(),anyInt(),anyDouble(),anyMap())).thenReturn(1);
        when(logs.insert(any(MemoryEvolutionLog.class))).thenReturn(1);
        when(similarity.strategy()).thenReturn("text");
    }

    @Test void exactMergeKeepsHigherConfidenceAndCountsUnkeyedObservations() {
        var keep=item(1,"contact","fact",0.9); var duplicate=item(2,"contact","fact",0.5);
        when(mapper.selectList(any())).thenReturn(List.of(keep,duplicate));
        assertEquals(1,service.mergeDuplicates());
        verify(mapper).changeStatus(eq(2L),eq("SUPERSEDED"),any());
        verify(mapper).mergeMetadata(1L,2,0.9,Map.of());
        verify(evidence).copyDistinctEvidence(List.of(2L),1L);
        verify(profiles).refreshAfterMutation(keep);
        verify(mapper,never()).updateById(any(MemoryItem.class));
    }

    @Test void exactMergeUsesSourceCountTieBreaker() {
        var lower=item(1,"contact","fact",0.8); var richer=item(2,"contact","fact",0.8); richer.setSourceCount(3);
        when(mapper.selectList(any())).thenReturn(List.of(lower,richer));
        assertEquals(1,service.mergeDuplicates());
        verify(mapper).changeStatus(eq(1L),eq("SUPERSEDED"),any());
        verify(mapper).mergeMetadata(2L,4,0.8,Map.of());
    }

    @Test void exactIdentityPreservesCaseAndWhitespace() {
        when(mapper.selectList(any())).thenReturn(List.of(item(1,"contact","a b",0.9),item(2,"contact","ab",0.5)));
        assertEquals(0,service.mergeDuplicates());
        verifyNoInteractions(evidence,profiles);
    }

    @Test void similarMergeDoesNotCrossSubjectOrScope() {
        var a=item(1,"alice","fact a",0.9); var b=item(2,"bob","fact b",0.8);
        var c=item(3,"alice","fact c",0.5); c.setScopeId("other");
        when(mapper.selectList(any())).thenReturn(List.of(a,b,c));
        assertEquals(0,service.mergeSimilar());
        verify(similarity,never()).similarity(any(),any());
        verifyNoInteractions(evidence,profiles);
    }

    @Test void similarMergeUsesFreshScopedRows() {
        var a=item(1,"contact","fact a",0.9); var b=item(2,"contact","fact b",0.5);
        when(mapper.selectList(any())).thenReturn(List.of(a,b));
        when(similarity.similarity(any(),any())).thenReturn(0.95);
        assertEquals(1,service.mergeSimilar());
        verify(evidence).copyDistinctEvidence(List.of(2L),1L);
    }

    @Test void similarMergeKeepsTheCentreUsedForSimilarityEvenAfterSourceUpdates() {
        var centre=item(1,"contact","fact a",0.9); var candidate=item(2,"contact","fact b",0.5);
        var updatedCandidate=item(2,"contact","fact b",0.98);
        when(mapper.selectList(any())).thenReturn(List.of(centre,updatedCandidate));
        assertEquals(1,store.merge(List.of(centre,candidate),"MERGE_SIMILAR",0.9,"text"));
        verify(mapper).changeStatus(eq(2L),eq("SUPERSEDED"),any());
        verify(mapper).mergeMetadata(1L,2,0.98,Map.of());
    }

    @Test void confirmedDifferentFactCannotBeAbsorbed() {
        var a=item(1,"contact","fact a",0.9); var b=item(2,"contact","fact b",0.5); b.setAttributesJson(Map.of("ownerConfirmed",true));
        when(mapper.selectList(any())).thenReturn(List.of(a,b));
        assertEquals(0,store.merge(List.of(a,b),"MERGE_SIMILAR",0.9,"text"));
        verifyNoInteractions(evidence,logs,profiles);
    }

    @Test void evidenceFailureEscapesTransactionBeforeLifecycleChanges() {
        var a=item(1,"contact","fact",0.9); var b=item(2,"contact","fact",0.5);
        when(mapper.selectList(any())).thenReturn(List.of(a,b));
        when(evidence.copyDistinctEvidence(anyList(),anyLong())).thenThrow(new IllegalStateException("offline"));
        assertThrows(IllegalStateException.class,()->store.merge(List.of(a,b),"MERGE_EXACT",1,"text"));
        verify(mapper,never()).changeStatus(anyLong(),anyString(),any());
        verifyNoInteractions(profiles);
    }

    @Test void forgettingKeepsFreshlyAccessedFacts() {
        var hot=item(6,"contact","hot",0.5); hot.setSourceCount(5); hot.setLastAccessedAt(LocalDateTime.now());
        when(mapper.selectList(any())).thenReturn(List.of(hot));
        assertEquals(0,service.forgetStale());
        verify(mapper,never()).changeStatus(anyLong(),anyString(),any());
    }

    @Test void forgettingExpiresOldLowValueFactsAndRebuildsProfile() {
        var stale=item(5,"contact","stale",0.1);
        when(mapper.selectList(any())).thenReturn(List.of(stale));
        assertEquals(1,service.forgetStale());
        verify(mapper).changeStatus(eq(5L),eq("EXPIRED"),any());
        verify(profiles).refreshAfterMutation(stale);
    }

    @Test void forgettingRechecksConfirmationAfterLock() {
        var hint=item(5,"contact","stale",0.1);
        var confirmed=item(5,"contact","stale",0.1); confirmed.setAttributesJson(Map.of("ownerConfirmed",true));
        when(mapper.selectList(any())).thenReturn(List.of(confirmed));
        assertFalse(store.forget(hint,properties.getEvolution().getForget()));
        verify(mapper,never()).changeStatus(anyLong(),anyString(),any());
    }

    private MemoryItem item(long id,String subject,String content,double confidence) {
        return MemoryItem.builder().id(id).ownerId("owner").subjectType("CONTACT").subjectId(subject).memoryType("FACT")
                .scopeType("USER").scopeId("global").content(content).confidenceScore(confidence).importanceScore(0.1)
                .status("ACTIVE").sourceCount(1).createdAt(LocalDateTime.now().minusDays(40)).build();
    }
}
