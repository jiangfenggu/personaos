package com.personaos.memory.longterm.service;

import com.personaos.config.PersonaProperties;
import com.personaos.memory.longterm.mapper.MemoryRecallLogMapper;
import com.personaos.memory.longterm.model.MemoryRecallLog;
import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MemoryRecallLogStoreTest {

    private final MemoryRecallLogMapper mapper = mock(MemoryRecallLogMapper.class);
    private final PersonaProperties properties = new PersonaProperties();
    private final OwnerIdentityService ownerIdentityService = new OwnerIdentityService(properties);
    private final SensitiveMemoryFilter sensitiveMemoryFilter = new SensitiveMemoryFilter();
    private final MemoryRecallLogStore store =
            new MemoryRecallLogStore(mapper, ownerIdentityService, sensitiveMemoryFilter);

    @Test
    void recordsRecallLogWithRedactedPreview() {
        MemorySubject subject = new MemorySubject("owner", "CONTACT", "contact:alice");

        store.record("task-1", subject, message(), List.of(1L, 2L),
                "### 长期记忆 ###\npassword=abc123");

        ArgumentCaptor<MemoryRecallLog> captor = ArgumentCaptor.forClass(MemoryRecallLog.class);
        verify(mapper).insert(captor.capture());
        MemoryRecallLog inserted = captor.getValue();
        assertEquals("task-1", inserted.getTaskId());
        assertEquals("owner", inserted.getOwnerId());
        assertEquals("CONTACT", inserted.getSubjectType());
        assertEquals("contact:alice", inserted.getSubjectId());
        assertEquals("WECHAT", inserted.getChannel());
        assertEquals("1,2", inserted.getRecalledMemoryIds());
        assertFalse(inserted.getContextPreview().contains("abc123"));
        assertEquals(2, inserted.getMetadataJson().get("memoryCount"));
    }

    @Test
    void listsRecallLogsThroughMapper() {
        when(mapper.selectList(any())).thenReturn(List.of(MemoryRecallLog.builder()
                .taskId("task-1")
                .build()));

        assertEquals(1, store.list("task-1", null, 50).size());
    }

    private IncomingMessage message() {
        return IncomingMessage.builder()
                .channel("WECHAT")
                .fromId("friend")
                .fromName("friend")
                .content("hello")
                .build();
    }
}
