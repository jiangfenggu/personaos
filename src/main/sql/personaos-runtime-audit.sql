-- ============================================================
-- PersonaOS runtime audit extension
-- ============================================================
-- 该脚本补齐 task_run 与 task_event。现阶段项目还没有 Flyway，
-- 所以本文件作为 src/main/sql/personaos.sql 之后的增量 SQL 执行。

-- task_run 记录每一次 Worker/Agent 执行尝试。一个 task 可能因为重试或恢复产生多条 run。
CREATE TABLE IF NOT EXISTS task_run (
    run_id UUID PRIMARY KEY,
    task_id VARCHAR(64) NOT NULL,
    agent_name VARCHAR(64) NOT NULL,
    attempt INTEGER NOT NULL,
    status VARCHAR(32) NOT NULL,
    started_at TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    last_heartbeat_at TIMESTAMP WITHOUT TIME ZONE,
    ended_at TIMESTAMP WITHOUT TIME ZONE,
    outcome VARCHAR(32),
    summary TEXT,
    error_message TEXT,
    metadata JSONB DEFAULT '{}'::jsonb
);

CREATE INDEX IF NOT EXISTS idx_task_run_task_id ON task_run(task_id);
CREATE INDEX IF NOT EXISTS idx_task_run_agent_name ON task_run(agent_name);
CREATE INDEX IF NOT EXISTS idx_task_run_started_at ON task_run(started_at);
CREATE INDEX IF NOT EXISTS idx_task_run_outcome ON task_run(outcome);

COMMENT ON TABLE task_run IS '任务单次执行记录表，用于审计 attempt、agent、耗时和结果';
COMMENT ON COLUMN task_run.run_id IS '单次运行 UUID';
COMMENT ON COLUMN task_run.agent_name IS '执行该任务的 Agent 或内置处理器名称';
COMMENT ON COLUMN task_run.outcome IS '运行结果：SUCCESS/FAILED/SUSPENDED/REQUEUED/SKIPPED';
COMMENT ON COLUMN task_run.metadata IS '运行元数据 JSON，例如 taskType、priority、retryCount';

-- task_event 是 append-only 的事实事件流，用于控制台、复盘和失败学习。
CREATE TABLE IF NOT EXISTS task_event (
    id BIGSERIAL PRIMARY KEY,
    task_id VARCHAR(64) NOT NULL,
    run_id UUID,
    kind VARCHAR(64) NOT NULL,
    payload JSONB DEFAULT '{}'::jsonb,
    operator VARCHAR(64),
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_task_event_task_id ON task_event(task_id);
CREATE INDEX IF NOT EXISTS idx_task_event_run_id ON task_event(run_id);
CREATE INDEX IF NOT EXISTS idx_task_event_kind ON task_event(kind);
CREATE INDEX IF NOT EXISTS idx_task_event_created_at ON task_event(created_at);
CREATE INDEX IF NOT EXISTS idx_task_event_payload_gin ON task_event USING GIN (payload);

COMMENT ON TABLE task_event IS '任务结构化事件表，记录状态、草稿、网关和 Worker 遥测事件';
COMMENT ON COLUMN task_event.kind IS '事件类型，例如 task_running、draft_approved、gateway_send_failed';
COMMENT ON COLUMN task_event.payload IS '事件结构化载荷 JSONB';
