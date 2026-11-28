package com.personaos.memory.longterm.service;

import com.personaos.memory.longterm.mapper.*;
import com.personaos.memory.longterm.model.*;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Replay acceptance and transaction failure propagation, independent of orchestration. */
class MemoryFactStoreTest {
    private final MemoryItemMapper items=mock(MemoryItemMapper.class);
    private final MemoryEvidenceMapper evidence=mock(MemoryEvidenceMapper.class);
    private final MemoryProfileProjector profiles=mock(MemoryProfileProjector.class);
    private final OwnerIdentityService owners=mock(OwnerIdentityService.class);
    private final MemorySubjectResolver resolver=mock(MemorySubjectResolver.class);
    private final MemoryFactStore store=new MemoryFactStore(items,evidence,owners,resolver,profiles);
    private final MemorySubject subject=new MemorySubject("owner","CONTACT","friend");
    private final IncomingMessage message=IncomingMessage.builder().channel("WECHAT").fromId("friend").content("fact").build();

    @BeforeEach void setup() {
        when(owners.normalizeChannel(any())).thenReturn("WECHAT");
        when(resolver.scopeIdFor(message)).thenReturn("scope");
        when(items.acceptSource(anyLong())).thenReturn(1);
        when(evidence.insertIfAbsent(any())).thenReturn(1);
    }

    @Test void newFactAndEvidencePrecedeProjection() {
        when(items.insertFactIfAbsent(any())).thenAnswer(call->{ MemoryItem item=call.getArgument(0); item.setId(42L); return 1; });
        assertTrue(store.remember(subject,message,100L,List.of("fact","fact"),"redacted"));
        var row=org.mockito.ArgumentCaptor.forClass(MemoryItem.class);
        verify(items).insertFactIfAbsent(row.capture());
        assertEquals("FACT",row.getValue().getMemoryType()); assertEquals("scope",row.getValue().getScopeId());
        var source=org.mockito.ArgumentCaptor.forClass(MemoryEvidence.class);
        var order=inOrder(items,evidence,profiles);
        order.verify(items).lockSubject("owner","CONTACT","friend");
        order.verify(evidence).insertIfAbsent(source.capture());
        order.verify(items).acceptSource(42L);
        order.verify(profiles).rebuildProfile(subject,message,List.of(42L));
        assertEquals("100",source.getValue().getEvidenceId()); assertEquals("redacted",source.getValue().getEvidenceExcerpt());
    }

    @Test void replayDoesNotIncrementOrRebuild() {
        when(items.selectOne(any())).thenReturn(MemoryItem.builder().id(7L).build());
        when(evidence.insertIfAbsent(any())).thenReturn(0);
        assertFalse(store.remember(subject,message,100L,List.of("fact"),"redacted"));
        verify(items,never()).acceptSource(anyLong()); verifyNoInteractions(profiles);
    }

    @Test void unkeyedObservationIsExplicitlyIndependent() {
        when(items.selectOne(any())).thenReturn(MemoryItem.builder().id(7L).build());
        assertTrue(store.remember(subject,message,null,List.of("fact"),"redacted"));
        verify(items).acceptSource(7L); verifyNoInteractions(evidence);
    }

    @Test void projectionFailureEscapesForAtomicRollback() {
        when(items.selectOne(any())).thenReturn(MemoryItem.builder().id(7L).build());
        doThrow(new IllegalStateException("projection failed")).when(profiles).rebuildProfile(any(),any(),anyList());
        assertThrows(IllegalStateException.class,()->store.remember(subject,message,100L,List.of("fact"),"redacted"));
    }
}
