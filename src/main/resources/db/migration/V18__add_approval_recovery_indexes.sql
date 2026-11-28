-- 审批回流查询索引；不修改已有迁移，pgvector 仍不参与默认启动。
CREATE INDEX IF NOT EXISTS idx_content_piece_video_pending ON content_piece(video_pending_id);
CREATE INDEX IF NOT EXISTS idx_content_piece_publish_pending ON content_piece(publish_pending_id);
CREATE INDEX IF NOT EXISTS idx_pending_tool_content_terminal
    ON pending_tool_call(task_id, id)
    WHERE agent_name = 'content' AND status IN ('EXECUTED', 'FAILED', 'REJECTED');
CREATE INDEX IF NOT EXISTS idx_draft_sending_approved_at
    ON draft_message(approved_at) WHERE status = 'SENDING';
