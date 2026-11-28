package com.personaos.social;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.personaos.ai.AiChatResult;
import com.personaos.ai.AiRouterService;
import com.personaos.approval.service.DraftService;
import com.personaos.approval.service.OwnerCommandDetector;
import com.personaos.cognition.CognitionEngine;
import com.personaos.config.RagProperties;
import com.personaos.context.ContextAssembler;
import com.personaos.context.ContextBlock;
import com.personaos.context.ContextOptimizer;
import com.personaos.context.InMemoryReplacementCacheStore;
import com.personaos.memory.longterm.service.LongTermMemoryService;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.persona.EnvironmentProvider;
import com.personaos.persona.PersonaService;
import com.personaos.rag.RagService;
import com.personaos.runtime.TaskStatus;
import com.personaos.runtime.TaskStep;
import com.personaos.security.SecurityFilter;
import com.personaos.wechat.service.ChatContextService;
import com.personaos.wechat.service.ChatMessageService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SocialMessageHandlerTest {

  private final SecurityFilter securityFilter = mock(SecurityFilter.class);
  private final PersonaService personaService = mock(PersonaService.class);
  private final AiRouterService aiRouterService = mock(AiRouterService.class);
  private final DraftService draftService = mock(DraftService.class);
  private final ChatMessageService chatMessageService = mock(ChatMessageService.class);
  private final ChatContextService contextService = mock(ChatContextService.class);
  private final EnvironmentProvider envProvider = mock(EnvironmentProvider.class);
  private final OwnerIdentityService ownerIdentityService = mock(OwnerIdentityService.class);
  private final CognitionEngine cognitionEngine = mock(CognitionEngine.class);
  private final OwnerCommandDetector ownerCommandDetector = mock(OwnerCommandDetector.class);
  private final LongTermMemoryService longTermMemoryService = mock(LongTermMemoryService.class);
  private final ContextAssembler contextAssembler = new ContextAssembler();
  private final ContextOptimizer contextOptimizer =
      new ContextOptimizer(new InMemoryReplacementCacheStore(), parts -> "summary");
  private final RagService ragService = mock(RagService.class);
  private final RagProperties ragProperties = new RagProperties();
  private final SocialReplyPipeline socialReplyPipeline =
      new SocialReplyPipeline(
          securityFilter,
          personaService,
          aiRouterService,
          draftService,
          chatMessageService,
          contextService,
          envProvider,
          ownerIdentityService,
          cognitionEngine,
          longTermMemoryService,
          contextAssembler,
          contextOptimizer,
          ragService,
          ragProperties,
          mock(com.personaos.approval.risk.RiskReviewService.class),
          mock(com.personaos.memory.longterm.service.MemorySubjectResolver.class));
  private final SocialMessageHandler handler =
      new SocialMessageHandler(draftService, ownerCommandDetector, socialReplyPipeline);

  @Test
  void approvedSocialReplyCreatesDraftWithTaskIdAndSuspendsForApproval() {
    IncomingMessage message = message("friend_001", "friend", "hello");
    when(ownerIdentityService.ownerIdFor("WECHAT")).thenReturn("owner");
    when(ownerIdentityService.ownerKey()).thenReturn("owner");
    when(securityFilter.check(message)).thenReturn(SecurityFilter.FilterResult.ok());
    when(cognitionEngine.decide(message, "owner"))
        .thenReturn(new CognitionEngine.Decision("APPROVE", "ok", null));
    when(envProvider.getCurrentEnv())
        .thenReturn(
            Map.of(
                "date", "2026-05-19",
                "time", "10:00:00",
                "dayOfWeek", "星期二",
                "timezone", "Asia/Shanghai",
                "location", "Wuhan",
                "weather", "sunny",
                "holidayInfo", "none",
                "todayNews", "1. headline"));
    when(contextService.getRecentHistory(org.mockito.ArgumentMatchers.anyString(), eq(10)))
        .thenReturn("history");
    when(longTermMemoryService.recallBlocksForMessage(message, 5, "task-1"))
        .thenReturn(List.of(ContextBlock.of("long_term_memory", "长期记忆", "memory", 30, 1000)));
    when(personaService.buildSocialSystemPrompt(
            eq("friend"), org.mockito.ArgumentMatchers.anyString()))
        .thenReturn("system");
    when(aiRouterService.chat(null, "system", "hello"))
        .thenReturn(AiChatResult.ok("reply", "DEEPSEEK_DEFAULT"));
    when(draftService.saveDraftAndNotify(
            "WECHAT", "task-1", "friend_001", "friend", "hello", "reply", "DEEPSEEK_DEFAULT"))
        .thenReturn("draft-1");

    SocialMessageHandler.HandleResult result = handler.handle(message, "task-1");

    assertEquals(TaskStatus.SUSPENDED, result.status());
    assertEquals(TaskStep.AWAITING_APPROVAL, result.currentStep());
    assertEquals("draft-1", result.draftId());
    ArgumentCaptor<String> contextCaptor = ArgumentCaptor.forClass(String.class);
    verify(personaService).buildSocialSystemPrompt(eq("friend"), contextCaptor.capture());
    String promptContext = contextCaptor.getValue();
    assertTrue(promptContext.contains("### 当前环境感知 ###"));
    assertTrue(promptContext.contains("日期：2026-05-19"));
    assertTrue(promptContext.contains("时间：10:00:00"));
    assertTrue(promptContext.contains("天气：sunny"));
    assertTrue(promptContext.contains("节假日：none"));
    assertTrue(promptContext.contains("1. headline"));
    assertTrue(promptContext.contains("### 最近对话记忆 ###"));
    assertTrue(promptContext.contains("history"));
    assertTrue(promptContext.contains("### 长期记忆 ###"));
    assertTrue(promptContext.contains("memory"));
    verify(draftService)
        .saveDraftAndNotify(
            "WECHAT", "task-1", "friend_001", "friend", "hello", "reply", "DEEPSEEK_DEFAULT");
  }

  @Test
  void suspendedDecisionDoesNotGenerateDraftOrCallAi() {
    IncomingMessage message = message("friend_001", "friend", "pay now");
    when(ownerIdentityService.ownerIdFor("WECHAT")).thenReturn("owner");
    when(ownerIdentityService.ownerKey()).thenReturn("owner");
    when(securityFilter.check(message)).thenReturn(SecurityFilter.FilterResult.ok());
    when(cognitionEngine.decide(message, "owner"))
        .thenReturn(new CognitionEngine.Decision("SUSPEND", "financial operation", null));

    SocialMessageHandler.HandleResult result = handler.handle(message, "task-2");

    assertEquals(TaskStatus.SUSPENDED, result.status());
    assertEquals(TaskStep.RISK_REVIEW, result.currentStep());
    assertEquals("financial operation", result.reason());
    verifyNoInteractions(aiRouterService, draftService);
  }

  private IncomingMessage message(String fromId, String fromName, String content) {
    return IncomingMessage.builder()
        .channel("WECHAT")
        .fromId(fromId)
        .fromName(fromName)
        .content(content)
        .isGroup(false)
        .build();
  }
}
