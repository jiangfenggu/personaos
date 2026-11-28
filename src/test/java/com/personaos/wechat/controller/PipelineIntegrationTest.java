package com.personaos.wechat.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.personaos.approval.service.OwnerCommandDetector;
import com.personaos.model.IncomingMessage;
import com.personaos.model.enums.MessageType;
import com.personaos.runtime.TaskQueue;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class PipelineIntegrationTest {

  private final TaskQueue taskQueue = mock(TaskQueue.class);
  private final OwnerCommandDetector ownerCommandDetector = mock(OwnerCommandDetector.class);
  private final WechatController wechatController =
      new WechatController(taskQueue, ownerCommandDetector);

  @Test
  void queueFailureIsRetryableAndNotAcknowledgedAsSuccess() {
    when(taskQueue.submitInbound(any(), eq(false))).thenThrow(new IllegalStateException("unavailable"));
    ResponseEntity<String> response = wechatController.receiveMessage(
        IncomingMessage.builder().fromId("friend").content("hello").build());
    assertEquals(503, response.getStatusCode().value());
    assertEquals("failed_but_intercepted", response.getBody());
  }

  @Test
  void conflictingEventIdKeepsTheSubmissionConflictContract() {
    when(taskQueue.submitInbound(any(), eq(false))).thenThrow(
        new com.personaos.runtime.TaskSubmissionException("conflict", true));
    assertThrows(com.personaos.runtime.TaskSubmissionException.class, () ->
        wechatController.receiveMessage(IncomingMessage.builder().fromId("friend").content("hello").build()));
  }

  @Test
  void receiveMessageEnqueuesSocialReplyTask() {
    when(taskQueue.submitInbound(any(), eq(false))).thenReturn("task-1");

    IncomingMessage message =
        IncomingMessage.builder()
            .fromId("friend_001")
            .fromName("friend")
            .content("hello")
            .type(MessageType.TEXT)
            .isGroup(false)
            .receivedAt(LocalDateTime.now())
            .build();
    when(ownerCommandDetector.isOwnerCommand(message)).thenReturn(false);

    ResponseEntity<String> response = wechatController.receiveMessage(message);

    assertEquals("success", response.getBody());
    verify(taskQueue).submitInbound(message, false);
  }

  @Test
  void receiveMessageEnqueuesOwnerCommandAsHighPriorityTask() {
    when(taskQueue.submitInbound(any(), eq(true))).thenReturn("task-2");

    IncomingMessage message =
        IncomingMessage.builder()
            .fromId("owner")
            .fromName("owner")
            .content("y abc123")
            .type(MessageType.TEXT)
            .isGroup(false)
            .receivedAt(LocalDateTime.now())
            .build();
    when(ownerCommandDetector.isOwnerCommand(message)).thenReturn(true);

    ResponseEntity<String> response = wechatController.receiveMessage(message);

    assertEquals("success", response.getBody());
    verify(taskQueue).submitInbound(message, true);
  }
}
