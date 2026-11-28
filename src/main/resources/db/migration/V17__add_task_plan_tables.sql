-- V17: 多步编排一期（M1）——持久化任务执行计划。
--
-- 设计见 docs/multi-step-orchestration-design-2026-07-26.md。
-- task_checkpoint 是"执行到哪了"的断点流水；本迁移的 task_plan/task_plan_step 是
-- "要做什么"的预先声明。一期只做线性序（step_order），依赖表留二期。
-- 只加表，不回改历史迁移，保证 Flyway checksum 安全。

CREATE TABLE IF NOT EXISTS task_plan (
    id BIGSERIAL PRIMARY KEY,
    task_id VARCHAR(64) NOT NULL UNIQUE,
    plan_source VARCHAR(32) NOT NULL DEFAULT 'STATIC',
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT now(),
    updated_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT now()
);

COMMENT ON TABLE task_plan IS '任务的持久化执行计划（一个任务至多一份）';
COMMENT ON COLUMN task_plan.plan_source IS '计划来源：STATIC/PROCEDURAL_MEMORY/AI';
COMMENT ON COLUMN task_plan.status IS '聚合状态：ACTIVE/DONE/FAILED/CANCELLED';

CREATE TABLE IF NOT EXISTS task_plan_step (
    id BIGSERIAL PRIMARY KEY,
    plan_id BIGINT NOT NULL REFERENCES task_plan(id),
    step_order INT NOT NULL,
    step_key VARCHAR(64) NOT NULL,
    step_type VARCHAR(32) NOT NULL,
    input_json JSONB,
    output_json JSONB,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    retry_count INT NOT NULL DEFAULT 0,
    max_retries INT NOT NULL DEFAULT 1,
    pending_ref VARCHAR(64),
    error_message TEXT,
    updated_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT uq_task_plan_step_order UNIQUE (plan_id, step_order),
    CONSTRAINT uq_task_plan_step_key UNIQUE (plan_id, step_key)
);

COMMENT ON TABLE task_plan_step IS '计划中的步骤，一期按 step_order 线性执行';
COMMENT ON COLUMN task_plan_step.step_type IS '步骤类型：AI_CALL/TOOL_CALL/APPROVAL_GATE/INTERNAL';
COMMENT ON COLUMN task_plan_step.status IS '步骤状态机：PENDING→RUNNING→DONE/FAILED；RUNNING→SUSPENDED（审批门）；FAILED 可 resetForRetry 回 PENDING';
COMMENT ON COLUMN task_plan_step.pending_ref IS 'APPROVAL_GATE 挂起时关联的 pending_tool_call.id 或 draft_id，审批事件回流靠它找回步骤';

-- 审批事件按 pending_ref 找 SUSPENDED 步骤的关联键，必须有索引
-- （吸取 content_piece 的 pending_id 无索引教训）。
CREATE INDEX IF NOT EXISTS idx_task_plan_step_pending_ref ON task_plan_step(pending_ref);
CREATE INDEX IF NOT EXISTS idx_task_plan_step_plan_status ON task_plan_step(plan_id, status);
