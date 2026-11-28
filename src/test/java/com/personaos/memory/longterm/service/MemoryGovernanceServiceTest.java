package com.personaos.memory.longterm.service;

import com.personaos.memory.longterm.mapper.ExternalIdentityMapper;
import com.personaos.memory.longterm.mapper.MemoryEvidenceMapper;
import com.personaos.memory.longterm.mapper.MemoryEvolutionLogMapper;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.mapper.MemoryProfileMapper;
import com.personaos.memory.longterm.model.ExternalIdentity;
import com.personaos.memory.longterm.model.MemoryItem;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MemoryGovernanceServiceTest {

    private final MemoryItemMapper memoryItemMapper = mock(MemoryItemMapper.class);
    private final MemoryEvidenceMapper memoryEvidenceMapper = mock(MemoryEvidenceMapper.class);
    private final MemoryProfileMapper memoryProfileMapper = mock(MemoryProfileMapper.class);
    private final ExternalIdentityMapper externalIdentityMapper = mock(ExternalIdentityMapper.class);
    private final MemoryRecallLogStore recallLogStore = mock(MemoryRecallLogStore.class);
    private final MemoryEvolutionLogMapper memoryEvolutionLogMapper = mock(MemoryEvolutionLogMapper.class);
    private final HypothesisRuleService hypothesisRuleService = mock(HypothesisRuleService.class);
    private final MemoryGovernanceService service = new MemoryGovernanceService(
            memoryItemMapper,
            memoryEvidenceMapper,
            memoryProfileMapper,
            externalIdentityMapper,
            recallLogStore,
            memoryEvolutionLogMapper,
            hypothesisRuleService,
            org.mockito.Mockito.mock(MemoryProfileProjector.class)
    );

    @Test
    void updatesMemoryStatusUppercase() {
        MemoryItem source=MemoryItem.builder()
                .id(7L)
                .status("ACTIVE")
                .build();
        MemoryItem persisted=MemoryItem.builder().id(7L).status("DELETED")
                .validTo(java.time.LocalDateTime.now()).updatedAt(java.time.LocalDateTime.now()).build();
        when(memoryItemMapper.selectById(7L)).thenReturn(source,persisted);
        when(memoryItemMapper.selectOne(any())).thenReturn(source);
        when(memoryItemMapper.changeStatus(org.mockito.ArgumentMatchers.eq(7L),org.mockito.ArgumentMatchers.eq("DELETED"),any())).thenReturn(1);
        when(memoryEvolutionLogMapper.insert(any(com.personaos.memory.longterm.model.MemoryEvolutionLog.class))).thenReturn(1);

        MemoryItem updated = service.updateStatus(7L, "deleted");

        assertEquals("DELETED", updated.getStatus());
        assertEquals(persisted.getValidTo(), updated.getValidTo());
        assertEquals(persisted.getUpdatedAt(), updated.getUpdatedAt());
        verify(memoryItemMapper).changeStatus(org.mockito.ArgumentMatchers.eq(7L),org.mockito.ArgumentMatchers.eq("DELETED"),any());
    }

    @Test
    void throwsWhenMemoryMissing() {
        when(memoryItemMapper.selectById(99L)).thenReturn(null);

        assertThrows(MemoryNotFoundException.class, () -> service.updateStatus(99L, "DELETED"));
    }

    @Test
    void rejectsInvalidMemoryStatus() {
        when(memoryItemMapper.selectById(7L)).thenReturn(MemoryItem.builder()
                .id(7L)
                .status("ACTIVE")
                .build());

        assertThrows(IllegalArgumentException.class, () -> service.updateStatus(7L, "HIDDEN"));
    }

    @Test
    void delegatesRecallLogListing() {
        service.listRecallLogs("task-1", null, 50);

        verify(recallLogStore).list("task-1", null, 50);
    }

    @Test
    void listsItemsThroughMapper() {
        when(memoryItemMapper.selectList(any())).thenReturn(List.of(MemoryItem.builder().id(1L).build()));

        assertEquals(1, service.listItems("owner", "contact", null, "active", 50).size());
    }

    @Test
    void insertsNewIdentityMapping() {
        when(externalIdentityMapper.selectOne(any())).thenReturn(null);

        ExternalIdentity identity = service.upsertIdentity(new MemoryGovernanceService.IdentityMappingCommand(
                "owner",
                "contact",
                "contact:alice",
                "telegram",
                "user-7",
                "Alice"
        ));

        assertEquals("CONTACT", identity.getSubjectType());
        assertEquals("TELEGRAM", identity.getChannel());
        assertEquals("ACTIVE", identity.getStatus());
        verify(externalIdentityMapper).insert(identity);
    }

    @Test
    void updatesExistingIdentityMapping() {
        ExternalIdentity existing = ExternalIdentity.builder()
                .id(3L)
                .ownerId("owner")
                .channel("TELEGRAM")
                .externalId("user-7")
                .status("DISABLED")
                .build();
        when(externalIdentityMapper.selectOne(any())).thenReturn(existing);

        ExternalIdentity identity = service.upsertIdentity(new MemoryGovernanceService.IdentityMappingCommand(
                "owner",
                "contact",
                "contact:alice",
                "telegram",
                "user-7",
                "Alice"
        ));

        assertEquals("contact:alice", identity.getSubjectId());
        assertEquals("ACTIVE", identity.getStatus());
        verify(externalIdentityMapper).updateById(existing);
    }

    @Test
    void updatesIdentityStatus() {
        ExternalIdentity existing = ExternalIdentity.builder()
                .id(3L)
                .status("ACTIVE")
                .build();
        when(externalIdentityMapper.selectById(3L)).thenReturn(existing);

        ExternalIdentity identity = service.updateIdentityStatus(3L, "disabled");

        assertEquals("DISABLED", identity.getStatus());
        verify(externalIdentityMapper).updateById(existing);
    }

    @Test
    void rejectsInvalidIdentityStatus() {
        ExternalIdentity existing = ExternalIdentity.builder()
                .id(3L)
                .status("ACTIVE")
                .build();
        when(externalIdentityMapper.selectById(3L)).thenReturn(existing);

        assertThrows(IllegalArgumentException.class, () -> service.updateIdentityStatus(3L, "DELETED"));
    }
}
