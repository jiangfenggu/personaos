-- Stable keys protect business objects as well as the task snapshot. Nullable keys keep legacy rows readable.
ALTER TABLE chat_message ADD COLUMN operation_key VARCHAR(256);
CREATE UNIQUE INDEX uq_chat_message_operation ON chat_message(operation_key) WHERE operation_key IS NOT NULL;
ALTER TABLE draft_message ADD COLUMN operation_key VARCHAR(256);
ALTER TABLE draft_message ADD COLUMN version BIGINT NOT NULL DEFAULT 1;
ALTER TABLE draft_message ADD COLUMN send_attempt VARCHAR(64);
ALTER TABLE content_piece ADD COLUMN operation_key VARCHAR(256);
CREATE UNIQUE INDEX uq_content_piece_operation ON content_piece(operation_key) WHERE operation_key IS NOT NULL;

CREATE TABLE business_upgrade_audit (
    id BIGSERIAL PRIMARY KEY, entity_type VARCHAR(64) NOT NULL, entity_id VARCHAR(128) NOT NULL,
    original_record JSONB NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO business_upgrade_audit(entity_type,entity_id,original_record)
SELECT 'DRAFT',d.draft_id,to_jsonb(d) FROM draft_message d WHERE d.task_id IS NOT NULL;
WITH ranked AS (
    SELECT d.draft_id,d.task_id,row_number() OVER (PARTITION BY d.task_id
      ORDER BY (d.draft_id=t.draft_id) DESC NULLS LAST,d.created_at,d.draft_id) AS rank
    FROM draft_message d LEFT JOIN task_snapshot t ON t.task_id=d.task_id WHERE d.task_id IS NOT NULL
)
UPDATE draft_message d SET operation_key=CASE WHEN r.rank=1 THEN 'social:draft:'||r.task_id ELSE NULL END,
    status=CASE WHEN r.rank>1 AND d.status='PENDING' THEN 'LEGACY_REVIEW' ELSE d.status END
FROM ranked r WHERE d.draft_id=r.draft_id;
CREATE UNIQUE INDEX uq_draft_operation ON draft_message(operation_key) WHERE operation_key IS NOT NULL;

CREATE TABLE risk_review (
    id BIGSERIAL PRIMARY KEY, task_id VARCHAR(64) NOT NULL REFERENCES task_snapshot(task_id),
    payload_hash VARCHAR(64) NOT NULL, policy_version VARCHAR(64) NOT NULL,
    channel VARCHAR(32) NOT NULL, reason TEXT NOT NULL, summary TEXT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING', version BIGINT NOT NULL DEFAULT 1,
    note TEXT, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, decided_at TIMESTAMP,
    UNIQUE(task_id,payload_hash,policy_version), CHECK(status IN ('PENDING','APPROVED','REJECTED'))
);
CREATE INDEX idx_risk_review_pending ON risk_review(id) WHERE status='PENDING';

CREATE TABLE draft_notification (
    draft_id VARCHAR(64) PRIMARY KEY REFERENCES draft_message(draft_id),
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING', attempt VARCHAR(64), error TEXT,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK(status IN ('PENDING','SENDING','SENT','FAILED','UNKNOWN'))
);
-- Historical notifications are deliberately not replayed.
