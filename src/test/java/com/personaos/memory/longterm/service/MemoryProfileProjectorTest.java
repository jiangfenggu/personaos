package com.personaos.memory.longterm.service;

import com.personaos.config.PersonaProperties;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.mapper.MemoryProfileMapper;
import com.personaos.memory.longterm.model.MemoryItem;
import com.personaos.memory.longterm.model.MemoryProfile;
import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MemoryProfileProjectorTest {

    @org.junit.jupiter.api.BeforeEach void writesSucceed() {
        when(memoryProfileMapper.insert(any(MemoryProfile.class))).thenReturn(1);
        when(memoryProfileMapper.updateById(any(MemoryProfile.class))).thenReturn(1);
    }

    private final MemoryItemMapper memoryItemMapper = mock(MemoryItemMapper.class);
    private final MemoryProfileMapper memoryProfileMapper = mock(MemoryProfileMapper.class);
    private final PersonaProperties properties = new PersonaProperties();
    private final OwnerIdentityService ownerIdentityService = new OwnerIdentityService(properties);
    private final ProfessionalPersonalityClient professionalPersonalityClient = mock(ProfessionalPersonalityClient.class);
    private final ContactProfileAnalyzer contactProfileAnalyzer =
            new ContactProfileAnalyzer(professionalPersonalityClient);
    private final MemoryProfileProjector projector =
            new MemoryProfileProjector(memoryItemMapper, memoryProfileMapper, ownerIdentityService, contactProfileAnalyzer);

    @Test
    void rebuildProfileInsertsProfileFromActiveFacts() {
        MemorySubject subject = new MemorySubject("owner", "CONTACT", "WECHAT:friend");
        when(memoryItemMapper.selectList(any())).thenReturn(List.of(
                item(1L, "以后回复我简短一点", 0.9),
                item(2L, "我喜欢直接说结论", 0.8)
        ));
        when(memoryProfileMapper.selectOne(any())).thenReturn(null);

        projector.rebuildProfile(subject, message(), List.of(1L, 2L));

        ArgumentCaptor<MemoryProfile> captor = ArgumentCaptor.forClass(MemoryProfile.class);
        verify(memoryProfileMapper).insert(captor.capture());
        MemoryProfile inserted = captor.getValue();
        assertEquals("owner", inserted.getOwnerId());
        assertEquals("CONTACT", inserted.getSubjectType());
        assertEquals("WECHAT:friend", inserted.getSubjectId());
        assertEquals("friend", inserted.getProfileJson().get("displayName"));
        assertEquals("WECHAT", inserted.getProfileJson().get("channel"));
        assertTrue(inserted.getProfileJson().containsKey("who"));
        assertTrue(inserted.getProfileJson().containsKey("interests"));
        assertTrue(inserted.getProfileJson().containsKey("likes"));
        assertTrue(inserted.getProfileJson().containsKey("communicationStyle"));
        assertTrue(inserted.getProfileJson().containsKey("personalityHint"));
        assertTrue(inserted.getProfileJson().containsKey("replyAdvice"));
        assertEquals("1,2", inserted.getSourceMemoryIds());
        assertEquals(1, inserted.getVersion());
    }

    @Test
    void rebuildProfileUpdatesExistingProfileVersion() {
        MemorySubject subject = new MemorySubject("owner", "CONTACT", "WECHAT:friend");
        MemoryProfile existing = MemoryProfile.builder()
                .id(9L)
                .ownerId("owner")
                .subjectType("CONTACT")
                .subjectId("WECHAT:friend")
                .version(2)
                .profileJson(Map.of())
                .build();
        when(memoryItemMapper.selectList(any())).thenReturn(List.of(item(1L, "记住少寒暄", 0.9)));
        when(memoryProfileMapper.selectOne(any())).thenReturn(existing);

        projector.rebuildProfile(subject, message(), List.of(1L));

        ArgumentCaptor<MemoryProfile> captor = ArgumentCaptor.forClass(MemoryProfile.class);
        verify(memoryProfileMapper).updateById(captor.capture());
        assertEquals(3, captor.getValue().getVersion());
        assertEquals("1", captor.getValue().getSourceMemoryIds());
    }

    @Test
    void buildContextIncludesProfileAndLimitedFacts() {
        MemorySubject subject = new MemorySubject("owner", "CONTACT", "WECHAT:friend");
        when(memoryProfileMapper.selectOne(any())).thenReturn(MemoryProfile.builder()
                .profileJson(Map.of(
                        "displayName", "friend",
                        "subjectType", "CONTACT",
                        "preferenceSummary", "以后回复我简短一点",
                        "interests", List.of("AI"),
                        "likes", List.of("以后回复我简短一点"),
                        "communicationStyle", Map.of("summary", "偏好短回复"),
                        "personalityHint", Map.of("summary", "可能偏目标导向，重视效率"),
                        "replyAdvice", List.of("回复控制在一到两句")
                ))
                .build());
        when(memoryItemMapper.selectList(any())).thenReturn(List.of(item(1L, "以后回复我简短一点", 0.9)));

        String context = projector.buildContext(subject, 5);

        assertTrue(context.contains("### 长期记忆 ###"));
        assertTrue(context.contains("主体: friend (CONTACT)"));
        assertTrue(context.contains("画像摘要: 以后回复我简短一点"));
        assertTrue(context.contains("兴趣: AI"));
        assertTrue(context.contains("沟通风格: 偏好短回复"));
        assertTrue(context.contains("性格提示: 可能偏目标导向，重视效率"));
        assertTrue(context.contains("回复建议: 回复控制在一到两句"));
        assertTrue(context.contains("1. 以后回复我简短一点"));
    }

    @Test
    void atomicProjectionNeverAnalyzesRawSecretsOrCallsExternalService() {
        var input=message(); input.setContent("我喜欢密码secret，不要保存这个密码");
        when(memoryItemMapper.selectList(any())).thenReturn(List.of(item(1L,"以后回复简短",0.9)));
        projector.rebuildProfile(new MemorySubject("owner","CONTACT","friend"),input,List.of(1L));
        var row=ArgumentCaptor.forClass(MemoryProfile.class);
        verify(memoryProfileMapper).insert(row.capture());
        org.junit.jupiter.api.Assertions.assertFalse(row.getValue().getProfileJson().toString().contains("secret"));
        org.mockito.Mockito.verifyNoInteractions(professionalPersonalityClient);
    }

    @Test
    void externalEnrichmentIsConditionalOnTheOriginalVersion() {
        var subject=new MemorySubject("owner","CONTACT","friend");
        when(memoryProfileMapper.selectOne(any())).thenReturn(MemoryProfile.builder().id(9L).version(3)
                .profileJson(Map.of("facts",List.of("fact"))).build());
        when(professionalPersonalityClient.analyze(any(),any(),any(),any())).thenReturn(Map.of("summary","external"));
        projector.enrichProfile(subject,message());
        verify(memoryProfileMapper).enrichIfCurrent(9L,3,Map.of("summary","external"));
        org.mockito.Mockito.verify(memoryProfileMapper,org.mockito.Mockito.never()).updateById(any(MemoryProfile.class));
    }

    private MemoryItem item(Long id, String content, double importance) {
        return MemoryItem.builder()
                .id(id)
                .content(content)
                .importanceScore(importance)
                .updatedAt(LocalDateTime.now())
                .build();
    }

    private IncomingMessage message() {
        return IncomingMessage.builder()
                .channel("WECHAT")
                .fromId("friend")
                .fromName("friend")
                .content("以后回复我简短一点")
                .build();
    }
}
