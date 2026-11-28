package com.personaos.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.model.IncomingMessage;
import com.personaos.runtime.TaskQueue;
import com.personaos.runtime.TaskStatus;
import com.personaos.runtime.TaskStep;
import com.personaos.social.SocialMessageHandler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SocialAgentWorkerTest {

  private final SocialMessageHandler messageHandler = mock(SocialMessageHandler.class);
  private final SocialAgentWorker worker = new SocialAgentWorker(messageHandler);
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void supportsOnlySocialReplyTask() {
    assertTrue(worker.supports(new TaskRunContext("task-1", "SOCIAL_REPLY", "{}", 0)));
  }

  @Test
  void runConvertsPayloadAndDelegatesToMessageHandler() throws Exception {
    String payload =
        mapper.writeValueAsString(new TaskQueue.SocialPayload("friend_001", "friend", "hello"));
    TaskRunContext context = new TaskRunContext("task-1", "SOCIAL_REPLY", payload, 0);
    when(messageHandler.handleClaimed(
            org.mockito.ArgumentMatchers.any(IncomingMessage.class), eq(context)))
        .thenReturn(SocialMessageHandler.HandleResult.awaitingApproval("draft-1"));

    AgentRunResult result = worker.run(context);

    ArgumentCaptor<IncomingMessage> messageCaptor = ArgumentCaptor.forClass(IncomingMessage.class);
    verify(messageHandler).handleClaimed(messageCaptor.capture(), eq(context));
    assertEquals("friend_001", messageCaptor.getValue().getFromId());
    assertEquals("WECHAT", messageCaptor.getValue().getChannel());
    assertEquals("friend", messageCaptor.getValue().getFromName());
    assertEquals("hello", messageCaptor.getValue().getContent());
    assertEquals(TaskStatus.SUSPENDED, result.status());
    assertEquals(TaskStep.AWAITING_APPROVAL, result.currentStep());
    assertEquals("draft-1", result.draftId());
  }
}
