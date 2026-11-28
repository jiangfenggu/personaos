package com.personaos.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.ai.AiChatResult;
import com.personaos.ai.AiRouterService;
import com.personaos.config.PersonaProperties;
import com.personaos.mcp.McpToolResult;
import com.personaos.mcp.McpToolService;
import com.personaos.runtime.TaskCheckpoint;
import com.personaos.runtime.TaskCheckpointStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ContentPipelineServiceTest {

  private final AiRouterService aiRouterService = mock(AiRouterService.class);
  private final ContentPieceMapper contentPieceMapper = mock(ContentPieceMapper.class);
  private final McpToolService mcpToolService = mock(McpToolService.class);
  private final TaskCheckpointStore checkpointStore = mock(TaskCheckpointStore.class);
  private final PersonaProperties properties = new PersonaProperties();
  private final ContentPipelineService service =
      new ContentPipelineService(
          aiRouterService,
          contentPieceMapper,
          mcpToolService,
          checkpointStore,
          properties,
          new ObjectMapper(),
          mock(ContentWriteStore.class));

  @Test
  void produceGeneratesNeutralScriptAndPersists() {
    when(aiRouterService.chat(any(), any(), any()))
        .thenReturn(AiChatResult.ok("脚本正文", "DEEPSEEK_DEFAULT"));

    ContentPiece piece = service.produce("AI 发展");

    assertEquals("SCRIPT_READY", piece.getStatus());
    assertEquals("脚本正文", piece.getScript());
    assertEquals("DEEPSEEK_DEFAULT", piece.getRoute());
    verify(contentPieceMapper).insert(any(ContentPiece.class));

    // 人格隔离：system prompt 必须是中立的，不含人格风格。
    ArgumentCaptor<String> systemCaptor = ArgumentCaptor.forClass(String.class);
    verify(aiRouterService).chat(any(), systemCaptor.capture(), any());
    assertTrue(systemCaptor.getValue().contains("客观中立"));
  }

  @Test
  void produceWithTaskIdCreatesVideoApprovalAndCheckpoint() {
    when(aiRouterService.chat(any(), any(), any()))
        .thenReturn(AiChatResult.ok("脚本正文", "DEEPSEEK_DEFAULT"));
    doAnswer(
            invocation -> {
              invocation.<ContentPiece>getArgument(0).setId(1L);
              return 1;
            })
        .when(contentPieceMapper)
        .insert(any(ContentPiece.class));
    when(mcpToolService.callTool(
            eq("content_generate_video"), any(), eq("task-1"), eq("content"), any()))
        .thenReturn(McpToolResult.pendingApproval(88L));

    ContentPipelineService.ContentWorkflowResult result = service.produce("task-1", "AI 发展");

    assertEquals(ContentPipelineService.WorkflowStatus.SUSPENDED, result.status());
    assertEquals(88L, result.pendingToolCallId());
    assertEquals(ContentPipelineService.STATUS_VIDEO_PENDING_APPROVAL, result.piece().getStatus());
    verify(checkpointStore)
        .save(
            eq("task-1"),
            eq("content"),
            eq(ContentPipelineService.STEP_SCRIPT_GENERATED),
            eq(TaskCheckpointStore.STATUS_DONE),
            any(),
            eq(ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED));
    verify(checkpointStore)
        .save(
            eq("task-1"),
            eq("content"),
            eq(ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED),
            eq(TaskCheckpointStore.STATUS_SUSPENDED),
            any(),
            eq("AWAIT_VIDEO_APPROVAL"));
  }

  @Test
  void produceRespectsCompletedVideoCheckpointWithoutCreatingDuplicateApproval() {
    ContentPiece piece =
        ContentPiece.builder()
            .id(1L)
            .status(ContentPipelineService.STATUS_VIDEO_REQUESTED)
            .videoUrl("video-asset")
            .build();
    when(checkpointStore.find("task-1", ContentPipelineService.STEP_SCRIPT_GENERATED))
        .thenReturn(
            TaskCheckpoint.builder().payload(java.util.Map.of("contentPieceId", 1L)).build());
    when(contentPieceMapper.selectById(1L)).thenReturn(piece);
    when(checkpointStore.find("task-1", ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED))
        .thenReturn(TaskCheckpoint.builder().status(TaskCheckpointStore.STATUS_DONE).build());

    when(mcpToolService.callTool(eq("content_publish"), any(), eq("task-1"), eq("content"), any()))
        .thenReturn(McpToolResult.pendingApproval(99L));
    ContentPipelineService.ContentWorkflowResult result = service.produce("task-1", "AI 发展");

    assertEquals(ContentPipelineService.WorkflowStatus.SUSPENDED, result.status());
    verify(mcpToolService, never())
        .callTool(eq("content_generate_video"), any(), any(), any(), any());
    verify(mcpToolService)
        .callTool(eq("content_publish"), any(), eq("task-1"), eq("content"), any());
  }
}
