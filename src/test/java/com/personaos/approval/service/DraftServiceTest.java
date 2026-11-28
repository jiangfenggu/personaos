package com.personaos.approval.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.personaos.approval.mapper.DraftMessageMapper;
import com.personaos.approval.model.DraftMessage;
import com.personaos.channel.*;
import com.personaos.config.PersonaProperties;
import com.personaos.memory.ProceduralMemoryService;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.runtime.*;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 审批必须以数据库为准，任何重试都不能隐式重发结果未知的消息。 */
class DraftServiceTest {
  private final DraftMessageMapper mapper = mock(DraftMessageMapper.class);
  private final TaskSnapshotStore snapshots = mock(TaskSnapshotStore.class);
  private final MessageDeliveryService delivery = mock(MessageDeliveryService.class);
  private final PersonaProperties properties = new PersonaProperties();
  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
  private final DraftService service =
      new DraftService(
          redis,
          properties,
          mock(ProceduralMemoryService.class),
          snapshots,
          delivery,
          new OwnerIdentityService(properties),
          mock(TaskEventStore.class),
          mapper,
          mock(com.personaos.social.SocialWriteStore.class),
          mock(DraftNotificationDelivery.class));
  private DraftMessage draft;

  @BeforeEach
  void setUp() {
    properties.getWechat().setOwnerId("owner");
    draft =
        DraftMessage.builder()
            .draftId("d1")
            .taskId("t1")
            .channel("WECHAT")
            .toId("friend")
            .toName("friend")
            .draftContent("reply")
            .status("PENDING")
            .expiresAt(LocalDateTime.now().plusMinutes(30))
            .build();
    when(mapper.selectById("d1")).thenReturn(draft);
    when(mapper.claimPending(anyString(), anyString(), any(), any())).thenReturn(1);
    when(mapper.transition(any(), any(), any(), any())).thenReturn(1);
    when(delivery.send(any(), any(), any(), any()))
        .thenReturn(new OutboundMessageResult("WECHAT", true, 200, "request", "ok", 1));
  }

  @Test
  void ownerIdentityRequiredEvenWhenServiceCalledDirectly() {
    assertThrows(
        SecurityException.class, () -> service.handleOwnerCommand("WECHAT", "attacker", "y d1"));
    verifyNoInteractions(mapper, delivery, redis);
  }

  @Test
  void approveClaimsBeforeSendingAndCompletesTask() {
    assertEquals("sent to friend", command("y d1"));
    var order = inOrder(mapper, delivery, snapshots);
    order.verify(mapper).claimPending(eq("d1"), eq("SENDING"), isNull(), any());
    order.verify(delivery).send("WECHAT", "friend", "reply", "approve-t1-d1");
    order.verify(mapper).transition(eq("d1"), eq("SENDING"), eq("SENT"), any());
    order
        .verify(snapshots)
        .transitionFrom("t1", TaskStatus.SUSPENDED, TaskStatus.RESUMED, TaskStep.SENDING, null);
    order
        .verify(snapshots)
        .transitionFrom("t1", TaskStatus.RESUMED, TaskStatus.DONE, TaskStep.COMPLETED, null);
    verifyNoInteractions(redis);
  }

  @Test
  void losingConcurrentApprovalCannotSend() {
    when(mapper.claimPending(any(), any(), any(), any())).thenReturn(0);
    command("y d1");
    verifyNoInteractions(delivery, snapshots);
  }

  @Test
  void editedContentPersistedBeforeSending() {
    command("e d1 edited");
    var order = inOrder(mapper, delivery);
    order.verify(mapper).claimPending(eq("d1"), eq("SENDING"), eq("edited"), any());
    order.verify(delivery).send("WECHAT", "friend", "edited", "edit-t1-d1");
  }

  @Test
  void rejectClaimsWithoutSending() {
    command("n d1");
    verify(mapper).claimPending(eq("d1"), eq("REJECTED"), isNull(), any());
    verifyNoInteractions(delivery);
    verify(snapshots)
        .transitionFrom(
            "t1", TaskStatus.SUSPENDED, TaskStatus.FAILED, TaskStep.FAILED, "owner rejected draft");
  }

  @Test
  void definiteRejectionLeavesDraftRetryableWithoutFailingTask() {
    when(delivery.send(any(), any(), any(), any()))
        .thenThrow(new MessageChannelException("WECHAT", "req", 400, false, "rejected"));
    command("y d1");
    verify(mapper).transition(eq("d1"), eq("SENDING"), eq("PENDING"), any());
    verifyNoInteractions(snapshots);
  }

  @Test
  void timeoutRequiresReconciliationInsteadOfRetry() {
    when(delivery.send(any(), any(), any(), any()))
        .thenThrow(new MessageChannelException("WECHAT", "req", 0, true, "timeout"));
    command("y d1");
    verify(mapper).transition(eq("d1"), eq("SENDING"), eq("SEND_UNCERTAIN"), any());
    draft.setStatus("SEND_UNCERTAIN");
    command("y d1");
    verify(delivery, times(1)).send(any(), any(), any(), any());
    verifyNoInteractions(snapshots);
  }

  @Test
  void ownerCanConfirmUnsentAfterOriginalExpiry() {
    draft.setStatus("SEND_UNCERTAIN");
    draft.setExpiresAt(LocalDateTime.now().minusHours(1));
    when(mapper.reopenUnsent(eq("d1"), any())).thenReturn(1);
    assertTrue(command("r d1").contains("重新开放"));
    verify(mapper).reopenUnsent(eq("d1"), argThat(expiry -> expiry.isAfter(LocalDateTime.now())));
    verifyNoInteractions(delivery);
  }

  @Test
  void ownerCanConfirmSentWithoutResending() {
    draft.setStatus("SEND_UNCERTAIN");
    command("s d1");
    verify(mapper).transition(eq("d1"), eq("SEND_UNCERTAIN"), eq("SENT"), any());
    verifyNoInteractions(delivery);
    verify(snapshots)
        .transitionFrom("t1", TaskStatus.RESUMED, TaskStatus.DONE, TaskStep.COMPLETED, null);
  }

  @Test
  void expiryCannotOverwriteClaimedDraft() {
    draft.setExpiresAt(LocalDateTime.now().minusMinutes(1));
    when(mapper.transition(eq("d1"), eq("PENDING"), eq("EXPIRED"), any())).thenReturn(0);
    when(mapper.claimPending(any(), any(), any(), any())).thenReturn(0);
    command("y d1");
    verifyNoInteractions(delivery);
  }

  @Test
  void compensationFinishesCommittedSendWithoutResending() {
    draft.setStatus("SENT");
    when(mapper.findUnreconciled()).thenReturn(List.of(draft));
    service.compensateExpiredDraftsOnSchedule();
    verify(snapshots)
        .transitionFrom("t1", TaskStatus.RESUMED, TaskStatus.DONE, TaskStep.COMPLETED, null);
    verifyNoInteractions(delivery);
  }

  private String command(String text) {
    return service.handleOwnerCommand("WECHAT", "owner", text);
  }
}
