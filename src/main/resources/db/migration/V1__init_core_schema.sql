-- PersonaOS core schema
-- This migration initializes the core business tables that already exist in the
-- legacy manual bootstrap SQL. It intentionally does not create the database
-- itself because Flyway runs inside an existing datasource.

CREATE TABLE IF NOT EXISTS chat_message (
    id BIGSERIAL PRIMARY KEY,
    conversation_id VARCHAR(128) NOT NULL,
    from_id VARCHAR(128),
    sender_type VARCHAR(32) NOT NULL,
    content TEXT,
    message_type VARCHAR(32),
    timestamp BIGINT,
    received_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    context JSONB DEFAULT '{}'::jsonb,
    env JSONB DEFAULT '{}'::jsonb,
    conversation_step INTEGER DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_chat_conversation ON chat_message(conversation_id);
CREATE INDEX IF NOT EXISTS idx_chat_received_at ON chat_message(received_at);
CREATE INDEX IF NOT EXISTS idx_chat_context_gin ON chat_message USING GIN (context);
CREATE INDEX IF NOT EXISTS idx_chat_env_gin ON chat_message USING GIN (env);

COMMENT ON TABLE chat_message IS '聊天消息存储表';
COMMENT ON COLUMN chat_message.conversation_id IS '会话ID(用户ID或群ID)';
COMMENT ON COLUMN chat_message.context IS '消息上下文(JSON格式)';

CREATE TABLE IF NOT EXISTS procedural_memory (
    id SERIAL PRIMARY KEY,
    task_type VARCHAR(64) NOT NULL,
    task_goal_summary TEXT,
    execution_path JSONB,
    step_count INTEGER NOT NULL,
    success BOOLEAN,
    confidence_score DOUBLE PRECISION DEFAULT 0.5,
    duration_ms BIGINT,
    token_used INTEGER,
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_pm_search
    ON procedural_memory (task_type, success, confidence_score DESC);
CREATE INDEX IF NOT EXISTS idx_pm_exact_match
    ON procedural_memory (task_type, execution_path);

CREATE TABLE IF NOT EXISTS task_snapshot (
    task_id VARCHAR(64) PRIMARY KEY,
    task_type VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    current_step VARCHAR(64) NOT NULL,
    from_id VARCHAR(128),
    from_name VARCHAR(128),
    content TEXT,
    draft_id VARCHAR(64),
    error_message TEXT,
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_task_snapshot_status ON task_snapshot(status);
CREATE INDEX IF NOT EXISTS idx_task_snapshot_updated_at ON task_snapshot(updated_at);
CREATE INDEX IF NOT EXISTS idx_task_snapshot_type_status ON task_snapshot(task_type, status);

COMMENT ON TABLE task_snapshot IS '任务最新快照表，用于断点恢复和控制台查询';
COMMENT ON COLUMN task_snapshot.status IS '任务生命周期状态：QUEUED/READY/RUNNING/SUSPENDED/RESUMED/BLOCKED/DONE/FAILED/ARCHIVED';
COMMENT ON COLUMN task_snapshot.current_step IS '任务当前业务步骤，例如 AWAITING_APPROVAL、RISK_REVIEW、COMPLETED';
COMMENT ON COLUMN task_snapshot.draft_id IS '任务关联的草稿ID，进入审批等待后写入';

CREATE TABLE IF NOT EXISTS task_state_transition (
    id BIGSERIAL PRIMARY KEY,
    task_id VARCHAR(64) NOT NULL,
    from_status VARCHAR(32),
    to_status VARCHAR(32) NOT NULL,
    to_step VARCHAR(64) NOT NULL,
    reason TEXT,
    operator VARCHAR(64) DEFAULT 'SYSTEM',
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_task_transition_task_id ON task_state_transition(task_id);
CREATE INDEX IF NOT EXISTS idx_task_transition_created_at ON task_state_transition(created_at);
CREATE INDEX IF NOT EXISTS idx_task_transition_to_status ON task_state_transition(to_status);

COMMENT ON TABLE task_state_transition IS '任务状态流转日志表，用于审计、恢复和进化引擎复盘';
COMMENT ON COLUMN task_state_transition.from_status IS '流转前状态，首次创建任务时为空';
COMMENT ON COLUMN task_state_transition.to_status IS '流转后状态';
COMMENT ON COLUMN task_state_transition.reason IS '挂起、失败、重试或人工操作原因';
