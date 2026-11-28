CREATE DATABASE persona_os
    WITH
    OWNER = postgres
    ENCODING = 'UTF8'
    CONNECTION LIMIT = -1;

-- 确保安装了扩展（通常默认已安装，用于支持更复杂的JSON操作）
-- CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

CREATE TABLE IF NOT EXISTS chat_message (
    -- 主键 ID，使用 BIGSERIAL 实现自增 BIGINT
                                            id BIGSERIAL PRIMARY KEY,

    -- 会话ID，增加索引以提升查询速度
                                            conversation_id VARCHAR(128) NOT NULL,

    -- 发送者ID
                                            from_id VARCHAR(128),

    -- 发送者类型（存字符串，例如 USER/AI）
                                            sender_type VARCHAR(32) NOT NULL,

    -- 消息内容（使用 TEXT 类型，防止长文本溢出）
                                            content TEXT,

    -- 消息类型（存字符串，例如 TEXT/IMAGE/VOICE）
                                            message_type VARCHAR(32),

    -- 原始时间戳
                                            timestamp BIGINT,

    -- 系统接收时间，默认为当前时间
                                            received_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,

    -- 消息上下文，使用 JSONB 类型
                                            context JSONB DEFAULT '{}'::jsonb,

    -- 环境信息，使用 JSONB 类型
                                            env JSONB DEFAULT '{}'::jsonb,

    -- 会话步数
                                            conversation_step INTEGER DEFAULT 0
);

-- 为常用查询字段创建索引
CREATE INDEX idx_chat_conversation ON chat_message(conversation_id);
CREATE INDEX idx_chat_received_at ON chat_message(received_at);

-- 如果后续需要对 JSONB 内部字段进行快速检索，可以创建 GIN 索引
CREATE INDEX idx_chat_context_gin ON chat_message USING GIN (context);
CREATE INDEX idx_chat_env_gin ON chat_message USING GIN (env);

-- 添加注释
COMMENT ON TABLE chat_message IS '聊天消息存储表';
COMMENT ON COLUMN chat_message.conversation_id IS '会话ID(用户ID或群ID)';
COMMENT ON COLUMN chat_message.context IS '消息上下文(JSON格式)';

-- 按照刚才重构的实体类，重新建表
CREATE TABLE procedural_memory (
                                   id SERIAL PRIMARY KEY,
                                   task_type VARCHAR(64) NOT NULL,               -- 任务类型（如 CONTENT_PRODUCTION）
                                   task_goal_summary TEXT,                       -- 任务目标描述（高层抽象）
                                   execution_path JSONB,                         -- 执行路径（用 JSONB 方便后期做高级查询）
                                   step_count INTEGER NOT NULL,                  -- 步骤数，配合代码里的 >=3 逻辑
                                   success BOOLEAN,                              -- 是否成功
                                   confidence_score DOUBLE PRECISION DEFAULT 0.5,-- 置信度
                                   duration_ms BIGINT,                           -- 平均耗时
                                   token_used INTEGER,                           -- 平均Token消耗
                                   created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

-- 建立复合索引（非常关键！）
-- 我们的新查询逻辑是：WHERE task_type = ? AND success = true ORDER BY confidence_score DESC
-- 这个索引能让阶段3的检索快到起飞
CREATE INDEX idx_pm_search ON procedural_memory (task_type, success, confidence_score DESC);

-- 为精确匹配更新历史记录加速的索引
CREATE INDEX idx_pm_exact_match ON procedural_memory (task_type, execution_path);

-- ============================================================
-- 任务运行时内核：PostgreSQL 持久化快照与状态流转日志
-- ============================================================
-- task_snapshot 保存每个任务的“最新状态”，用于任务恢复、控制台展示和故障排查。
-- Redis 只负责队列调度，不再作为任务状态的唯一存储。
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

-- task_state_transition 保存所有状态变化历史。
-- 它是后续“失败学习”和“反馈回流”的基础数据源。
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
