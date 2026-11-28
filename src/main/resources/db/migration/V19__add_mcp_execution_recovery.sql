-- MCP 执行恢复：业务请求幂等、尝试隔离、未知结果与可靠结果通知。
ALTER TABLE pending_tool_call
    ADD COLUMN request_key VARCHAR(64),
    ADD COLUMN execution_token VARCHAR(64),
    ADD COLUMN execution_deadline TIMESTAMP WITHOUT TIME ZONE,
    ADD COLUMN event_pending BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN decision_note TEXT;

CREATE UNIQUE INDEX idx_pending_tool_request_key ON pending_tool_call(request_key);
CREATE INDEX idx_pending_tool_execution_deadline ON pending_tool_call(execution_deadline)
    WHERE status IN ('PREPARING', 'EXECUTING');
CREATE INDEX idx_pending_tool_event_pending ON pending_tool_call(id) WHERE event_pending = TRUE;

CREATE TABLE tool_approval_transition (
    id BIGSERIAL PRIMARY KEY,
    pending_id BIGINT NOT NULL REFERENCES pending_tool_call(id),
    from_status VARCHAR(32),
    to_status VARCHAR(32) NOT NULL,
    execution_token VARCHAR(64),
    note TEXT,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_tool_approval_transition_pending ON tool_approval_transition(pending_id, id);

-- 升级前 EXECUTING 无法判断是否已外发，保守转为待人工核对，禁止重放。
UPDATE pending_tool_call SET status='UNCERTAIN', execution_token='legacy-' || id,
    decision_note='Legacy execution requires owner reconciliation'
    WHERE status='EXECUTING';
INSERT INTO tool_approval_transition(pending_id, from_status, to_status, execution_token, note)
    SELECT id, 'EXECUTING', status, execution_token, decision_note
    FROM pending_tool_call WHERE status='UNCERTAIN' AND execution_token LIKE 'legacy-%';
UPDATE pending_tool_call SET event_pending=TRUE WHERE status IN ('EXECUTED','FAILED','REJECTED');
COMMENT ON COLUMN pending_tool_call.status IS
    'PENDING/PREPARING/EXECUTING/UNCERTAIN/EXECUTED/FAILED/REJECTED; UNCERTAIN never auto retries';
COMMENT ON COLUMN pending_tool_call.request_key IS 'SHA-256 of caller scope and stable operation key; NULL for legacy records';
COMMENT ON COLUMN pending_tool_call.execution_token IS 'Unique per approval attempt; fences stale completion and owner reconciliation';
