-- 长任务断点表。
--
-- 任务快照 task_snapshot 只保存生命周期状态；task_checkpoint 保存“业务步骤已经完成到哪里、
-- 下一步应该从哪里恢复、该步骤产生了什么结构化结果”。这样 Worker/Dispatcher 重启后，
-- Agent 可以从 PostgreSQL 恢复业务进度，而不是依赖内存变量。

CREATE TABLE IF NOT EXISTS task_checkpoint (
    id BIGSERIAL PRIMARY KEY,
    task_id VARCHAR(64) NOT NULL,
    agent_name VARCHAR(64) NOT NULL,
    step_key VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    payload JSONB DEFAULT '{}'::jsonb,
    next_step_key VARCHAR(64),
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (task_id, step_key)
);

CREATE INDEX IF NOT EXISTS idx_task_checkpoint_task_id ON task_checkpoint(task_id);
CREATE INDEX IF NOT EXISTS idx_task_checkpoint_agent_name ON task_checkpoint(agent_name);
CREATE INDEX IF NOT EXISTS idx_task_checkpoint_status ON task_checkpoint(status);
CREATE INDEX IF NOT EXISTS idx_task_checkpoint_updated_at ON task_checkpoint(updated_at DESC);

COMMENT ON TABLE task_checkpoint IS '长任务业务断点表，记录每个任务步骤的完成状态、结果载荷和下一步';
COMMENT ON COLUMN task_checkpoint.task_id IS '关联 task_snapshot.task_id';
COMMENT ON COLUMN task_checkpoint.agent_name IS '写入断点的 Agent 名称';
COMMENT ON COLUMN task_checkpoint.step_key IS '业务步骤键，例如 SCRIPT_GENERATED、VIDEO_APPROVAL_REQUESTED';
COMMENT ON COLUMN task_checkpoint.status IS '断点状态：DONE/SUSPENDED/FAILED';
COMMENT ON COLUMN task_checkpoint.payload IS '步骤结果 JSON，例如 contentPieceId、pendingToolCallId、toolName';
COMMENT ON COLUMN task_checkpoint.next_step_key IS '恢复时建议执行的下一业务步骤';
