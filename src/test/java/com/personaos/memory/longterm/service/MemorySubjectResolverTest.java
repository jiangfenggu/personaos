package com.personaos.memory.longterm.service;

import com.personaos.config.PersonaProperties;
import com.personaos.memory.longterm.mapper.ExternalIdentityMapper;
import com.personaos.memory.longterm.model.ExternalIdentity;
import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MemorySubjectResolverTest {

    private final PersonaProperties properties = new PersonaProperties();
    private final OwnerIdentityService ownerIdentityService = new OwnerIdentityService(properties);
    private final ExternalIdentityMapper externalIdentityMapper = mock(ExternalIdentityMapper.class);
    private final MemorySubjectResolver resolver = new MemorySubjectResolver(ownerIdentityService, externalIdentityMapper);

    @Test
    void resolvesOwnerSubjectFromConfiguredChannelIdentity() {
        properties.getOwner().setDefaultChannel("WECHAT");
        properties.getOwner().getIdentities().put("WECHAT", "owner-wx");

        MemorySubject subject = resolver.resolve(message("WECHAT", "owner-wx", false, null));

        assertEquals("owner-wx", subject.ownerId());
        assertEquals(MemorySubjectResolver.SUBJECT_OWNER, subject.subjectType());
        assertEquals("WECHAT:owner-wx", subject.subjectId());
    }

    @Test
    void resolvesGroupSubjectBeforeContactSubject() {
        properties.getWechat().setOwnerId("owner-wx");

        MemorySubject subject = resolver.resolve(message("feishu", "member-1", true, "group-9"));

        assertEquals("owner-wx", subject.ownerId());
        assertEquals(MemorySubjectResolver.SUBJECT_GROUP, subject.subjectType());
        assertEquals("FEISHU:group-9", subject.subjectId());
        assertEquals("group-9", resolver.scopeIdFor(message("feishu", "member-1", true, "group-9")));
    }

    @Test
    void resolvesContactSubjectWithChannelQualifiedExternalId() {
        properties.getOwner().setDefaultChannel("WECHAT");
        properties.getWechat().setOwnerId("owner-wx");

        MemorySubject subject = resolver.resolve(message("telegram", "user-7", false, null));

        assertEquals("owner-wx", subject.ownerId());
        assertEquals(MemorySubjectResolver.SUBJECT_CONTACT, subject.subjectType());
        assertEquals("TELEGRAM:user-7", subject.subjectId());
        assertEquals("TELEGRAM:user-7", resolver.scopeIdFor(message("telegram", "user-7", false, null)));
    }

    @Test
    void resolvesContactSubjectFromExternalIdentityMapping() {
        properties.getOwner().setDefaultChannel("WECHAT");
        properties.getWechat().setOwnerId("owner-wx");
        when(externalIdentityMapper.selectOne(any())).thenReturn(ExternalIdentity.builder()
                .ownerId("owner-wx")
                .subjectType(MemorySubjectResolver.SUBJECT_CONTACT)
                .subjectId("contact:alice")
                .channel("TELEGRAM")
                .externalId("user-7")
                .status("ACTIVE")
                .build());

        MemorySubject subject = resolver.resolve(message("telegram", "user-7", false, null));

        assertEquals("owner-wx", subject.ownerId());
        assertEquals(MemorySubjectResolver.SUBJECT_CONTACT, subject.subjectType());
        assertEquals("contact:alice", subject.subjectId());
    }

    @Test
    void returnsNullWhenContactMessageHasNoExternalId() {
        assertNull(resolver.resolve(message("WECHAT", null, false, null)));
    }

    private IncomingMessage message(String channel, String fromId, boolean group, String groupId) {
        return IncomingMessage.builder()
                .channel(channel)
                .fromId(fromId)
                .fromName("sender")
                .content("以后回复我简短一点")
                .isGroup(group)
                .groupId(groupId)
                .build();
    }
}
