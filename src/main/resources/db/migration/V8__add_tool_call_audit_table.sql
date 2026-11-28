-- 工具调用审计表（接入 MCP / 执行 Agent 前的动作级安全基座）。
--
-- 系统说明要求"所有操作完整日志可追溯"，且高权限操作必须经过审批。SecurityFilter 只过滤
-- 入站消息文本，无法覆盖"读文件 vs 删文件"这类动作级风险。ToolGuard 在工具执行前做风险
-- 裁决并写入本表，未来 MCP / 执行 Agent 的每一次工具调用都会留痕。

CREATE TABLE IF NOT EXISTS tool_call_audit (
    id BIGSERIAL PRIMARY KEY,
    tool_name VARCHAR(128) NOT NULL,
    task_id VARCHAR(64),
    agent_name VARCHAR(64),
    args_summary TEXT,
    risk VARCHAR(32) NOT NULL,
    decision VARCHAR(32) NOT NULL,
    outcome VARCHAR(64),
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_tool_audit_tool ON tool_call_audit(tool_name);
CREATE INDEX IF NOT EXISTS idx_tool_audit_task ON tool_call_audit(task_id);
CREATE INDEX IF NOT EXISTS idx_tool_audit_created_at ON tool_call_audit(created_at DESC);

COMMENT ON TABLE tool_call_audit IS '工具调用安全裁决审计；ToolGuard 在工具执行前写入';
COMMENT ON COLUMN tool_call_audit.risk IS '风险等级（RiskLevel 名称）';
COMMENT ON COLUMN tool_call_audit.decision IS '裁决（ALLOW/REQUIRE_APPROVAL/DENY）';
