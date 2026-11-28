-- 工具调用人工审批队列。
--
-- ToolGuard 把写/外部工具裁决为 REQUIRE_APPROVAL 后，不再直接拒绝，而是写入本表并通知主人。
-- 主人批准后由 ToolApprovalService 真正执行（批准即授权，绕过二次裁决）；拒绝则只记录。
-- 这落实系统说明"高权限操作强制挂起、推主人审批、没有例外"，把 MCP 写操作接入人在回路。

CREATE TABLE IF NOT EXISTS pending_tool_call (
    id BIGSERIAL PRIMARY KEY,
    tool_name VARCHAR(128) NOT NULL,
    arguments TEXT,
    task_id VARCHAR(64),
    agent_name VARCHAR(64),
    risk VARCHAR(32),
    audit_id BIGINT,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    result_content TEXT,
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    decided_at TIMESTAMP WITHOUT TIME ZONE
);

CREATE INDEX IF NOT EXISTS idx_pending_tool_call_status ON pending_tool_call(status);
CREATE INDEX IF NOT EXISTS idx_pending_tool_call_created_at ON pending_tool_call(created_at DESC);
CREATE INDEX IF NOT EXISTS idx_pending_tool_call_audit_id ON pending_tool_call(audit_id);

COMMENT ON TABLE pending_tool_call IS '工具调用人工审批队列；ToolGuard 裁决为需审批的工具在此挂起等主人批准';
COMMENT ON COLUMN pending_tool_call.status IS '状态：PENDING/APPROVED/REJECTED/EXECUTED/FAILED';
COMMENT ON COLUMN pending_tool_call.audit_id IS '关联 tool_call_audit.id，用于审批后回填原始工具裁决审计';
