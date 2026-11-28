package com.personaos.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.personaos.content.ContentPiece;
import com.personaos.content.ContentPipelineService;
import com.personaos.content.ContentPipelineService.ContentWorkflowResult;
import com.personaos.runtime.TaskStatus;
import com.personaos.runtime.TaskStep;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.RiskLevel;
import org.junit.jupiter.api.Test;

class ContentAgentWorkerTest {

  private final ContentPipelineService contentPipelineService = mock(ContentPipelineService.class);
  private final ContentAgentWorker worker = new ContentAgentWorker(contentPipelineService);

  @Test
  void descriptorIsContentLaneRequiringApproval() {
    AgentDescriptor descriptor = worker.descriptor();
    assertTrue(descriptor.supports(TaskTypes.CONTENT_PRODUCTION));
    assertEquals("content", descriptor.lane());
    assertEquals(RiskLevel.L2_GENERATE_DRAFT, descriptor.defaultRisk());
    assertTrue(descriptor.requiresApprovalByDefault());
  }

  @Test
  void runProducesScriptFromPayloadTopic() throws Exception {
    ContentPiece piece = ContentPiece.builder().id(1L).topic("AI").status("SCRIPT_READY").build();
    when(contentPipelineService.produceClaimed(argThat(c -> "t1".equals(c.taskId())), eq("AI")))
        .thenReturn(ContentWorkflowResult.done(piece, "content script ready id=1"));

    AgentRunResult result =
        worker.run(
            new TaskRunContext("t1", TaskTypes.CONTENT_PRODUCTION, "{\"topic\":\"  AI  \"}", 0));

    assertEquals(TaskStatus.DONE, result.status());
    verify(contentPipelineService).produceClaimed(argThat(c -> "t1".equals(c.taskId())), eq("AI"));
  }

  @Test
  void runLimitsOverlongTopic() throws Exception {
    String longTopic = "A".repeat(140);
    String limitedTopic = "A".repeat(120);
    ContentPiece piece =
        ContentPiece.builder().id(3L).topic(limitedTopic).status("SCRIPT_READY").build();
    when(contentPipelineService.produceClaimed(
            argThat(c -> "t3".equals(c.taskId())), eq(limitedTopic)))
        .thenReturn(ContentWorkflowResult.done(piece, "content script ready id=3"));

    AgentRunResult result =
        worker.run(
            new TaskRunContext(
                "t3", TaskTypes.CONTENT_PRODUCTION, "{\"topic\":\"" + longTopic + "\"}", 0));

    assertEquals(TaskStatus.DONE, result.status());
    verify(contentPipelineService)
        .produceClaimed(argThat(c -> "t3".equals(c.taskId())), eq(limitedTopic));
  }

  @Test
  void runUsesDefaultTopicForBlankPayload() throws Exception {
    ContentPiece piece = ContentPiece.builder().id(2L).status("SCRIPT_READY").build();
    when(contentPipelineService.produceClaimed(argThat(c -> "t2".equals(c.taskId())), eq("今日热点")))
        .thenReturn(ContentWorkflowResult.done(piece, "content script ready id=2"));

    AgentRunResult result =
        worker.run(new TaskRunContext("t2", TaskTypes.CONTENT_PRODUCTION, "{}", 0));

    assertEquals(TaskStatus.DONE, result.status());
    verify(contentPipelineService)
        .produceClaimed(argThat(c -> "t2".equals(c.taskId())), eq("今日热点"));
  }

  @Test
  void runSuspendsWhenVideoApprovalIsPending() throws Exception {
    ContentPiece piece =
        ContentPiece.builder().id(4L).topic("AI").status("VIDEO_PENDING_APPROVAL").build();
    when(contentPipelineService.produceClaimed(argThat(c -> "t4".equals(c.taskId())), eq("AI")))
        .thenReturn(
            ContentWorkflowResult.suspended(
                piece, 42L, "video generation pending owner approval: 42"));

    AgentRunResult result =
        worker.run(new TaskRunContext("t4", TaskTypes.CONTENT_PRODUCTION, "{\"topic\":\"AI\"}", 0));

    assertEquals(TaskStatus.SUSPENDED, result.status());
    assertEquals(TaskStep.AWAITING_APPROVAL, result.currentStep());
    assertTrue(result.reason().contains("42"));
  }

  @Test
  void publishActionRequiresContentPieceId() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            worker.run(
                new TaskRunContext(
                    "t5", TaskTypes.CONTENT_PRODUCTION, "{\"action\":\"publish\"}", 0)));
  }
}
