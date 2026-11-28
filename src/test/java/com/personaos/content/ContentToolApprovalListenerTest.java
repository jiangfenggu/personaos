package com.personaos.content;

import com.personaos.config.PersonaProperties;
import com.personaos.mcp.ToolApprovalDecisionEvent;
import com.personaos.runtime.TaskCheckpointStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentToolApprovalListenerTest {

    private final ContentPieceMapper contentPieceMapper = mock(ContentPieceMapper.class);
    private final TaskCheckpointStore checkpointStore = mock(TaskCheckpointStore.class);
    private final com.personaos.runtime.TaskSnapshotStore snapshotStore = mock(com.personaos.runtime.TaskSnapshotStore.class);
    private final PersonaProperties properties = new PersonaProperties();
    private final ContentToolApprovalListener listener =
            new ContentToolApprovalListener(contentPieceMapper, checkpointStore, properties, snapshotStore);

    @org.junit.jupiter.api.BeforeEach
    void awaitingCheckpoint() {
        when(checkpointStore.find(any(), any())).thenReturn(com.personaos.runtime.TaskCheckpoint.builder()
                .status(TaskCheckpointStore.STATUS_SUSPENDED).build());
    }

    @Test
    void videoApprovalSuccessUpdatesPieceAndCheckpoint() {
        ContentPiece piece = ContentPiece.builder()
                .id(1L)
                .videoPendingId(88L)
                .status(ContentPipelineService.STATUS_VIDEO_PENDING_APPROVAL)
                .build();
        when(contentPieceMapper.selectOne(any())).thenReturn(piece);

        listener.onToolApprovalDecision(new ToolApprovalDecisionEvent(
                88L, "content_generate_video", "task-1", "content",
                "EXECUTED", true, "https://video.example/1.mp4"));

        assertEquals(ContentPipelineService.STATUS_VIDEO_REQUESTED, piece.getStatus());
        assertEquals("https://video.example/1.mp4", piece.getVideoUrl());
        verify(contentPieceMapper).updateById(piece);
        verify(checkpointStore).save(eq("task-1"), eq("content"),
                eq(ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED),
                eq(TaskCheckpointStore.STATUS_DONE),
                any(), eq("AWAIT_PUBLISH_APPROVAL"));
    }

    @Test
    void publishApprovalSuccessMarksPiecePublished() {
        ContentPiece piece = ContentPiece.builder()
                .id(2L)
                .publishPendingId(99L)
                .status(ContentPipelineService.STATUS_PUBLISH_PENDING_APPROVAL)
                .build();
        when(contentPieceMapper.selectOne(any())).thenReturn(piece);

        listener.onToolApprovalDecision(new ToolApprovalDecisionEvent(
                99L, "content_publish", "task-2", "content",
                "EXECUTED", true, "https://post.example/p/2"));

        assertEquals(ContentPipelineService.STATUS_PUBLISHED, piece.getStatus());
        assertEquals("https://post.example/p/2", piece.getPublishUrl());
        verify(contentPieceMapper).updateById(piece);
        verify(checkpointStore).save(eq("task-2"), eq("content"),
                eq(ContentPipelineService.STEP_PUBLISH_APPROVAL_REQUESTED),
                eq(TaskCheckpointStore.STATUS_DONE),
                any(), eq(null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectedVideoApprovalMarksPieceFailed() {
        ContentPiece piece = ContentPiece.builder()
                .id(3L)
                .videoPendingId(77L)
                .status(ContentPipelineService.STATUS_VIDEO_PENDING_APPROVAL)
                .build();
        when(contentPieceMapper.selectOne(any())).thenReturn(piece);

        listener.onToolApprovalDecision(new ToolApprovalDecisionEvent(
                77L, "content_generate_video", "task-3", "content",
                "REJECTED", false, null));

        assertEquals(ContentPipelineService.STATUS_FAILED, piece.getStatus());
        verify(contentPieceMapper).updateById(piece);
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(checkpointStore).save(eq("task-3"), eq("content"),
                eq(ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED),
                eq(TaskCheckpointStore.STATUS_FAILED),
                payloadCaptor.capture(), eq(null));
        assertEquals("rejected by owner", payloadCaptor.getValue().get("error"));
    }

    @Test
    void ignoresNonContentAgentEvents() {
        listener.onToolApprovalDecision(new ToolApprovalDecisionEvent(
                1L, "content_publish", "task-x", "execution",
                "EXECUTED", true, "ok"));

        verify(contentPieceMapper, never()).selectOne(any());
        verify(checkpointStore, never()).save(any(), any(), any(), any(), any(), any());
    }

    @Test
    void resolvedApprovalResumesTheOriginalTask() {
        when(contentPieceMapper.selectOne(any())).thenReturn(ContentPiece.builder().id(1L).build());
        listener.onToolApprovalDecision(new ToolApprovalDecisionEvent(
                88L, "content_generate_video", "task-1", "content", "EXECUTED", true, "video"));
        verify(snapshotStore).resumeForDispatch("task-1");
    }

    @Test
    void earlyEventWaitsForReconciliationInsteadOfCreatingCheckpoint() {
        when(contentPieceMapper.selectOne(any())).thenReturn(ContentPiece.builder().id(1L).build());
        when(checkpointStore.find(any(), any())).thenReturn(null);
        listener.onToolApprovalDecision(new ToolApprovalDecisionEvent(
                88L, "content_generate_video", "task-1", "content", "EXECUTED", true, "video"));
        verify(checkpointStore, never()).save(any(), any(), any(), any(), any(), any());
        verify(contentPieceMapper, never()).updateById(any(ContentPiece.class));
        verify(snapshotStore, never()).resumeForDispatch(any());
    }

    @Test
    void repeatedVideoEventCannotOverwritePublishStateOrWakeWaitingPublish() {
        ContentPiece piece = ContentPiece.builder().id(1L)
                .status(ContentPipelineService.STATUS_PUBLISH_PENDING_APPROVAL).build();
        when(contentPieceMapper.selectOne(any())).thenReturn(piece);
        when(checkpointStore.find(any(), any())).thenReturn(com.personaos.runtime.TaskCheckpoint.builder()
                .status(TaskCheckpointStore.STATUS_DONE).build());
        when(checkpointStore.listByTask("task-1")).thenReturn(java.util.List.of(
                com.personaos.runtime.TaskCheckpoint.builder().status(TaskCheckpointStore.STATUS_SUSPENDED).build()));
        listener.onToolApprovalDecision(new ToolApprovalDecisionEvent(
                88L, "content_generate_video", "task-1", "content", "EXECUTED", true, "old video"));
        assertEquals(ContentPipelineService.STATUS_PUBLISH_PENDING_APPROVAL, piece.getStatus());
        verify(contentPieceMapper, never()).updateById(any(ContentPiece.class));
        verify(snapshotStore, never()).resumeForDispatch(any());
    }
}
