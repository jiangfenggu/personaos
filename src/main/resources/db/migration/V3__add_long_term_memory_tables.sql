-- PersonaOS long-term memory schema
-- This migration adds the minimum viable tables for atomic memory items,
-- evidence tracing, and lightweight aggregated profiles.

CREATE TABLE IF NOT EXISTS memory_item (
    id BIGSERIAL PRIMARY KEY,
    owner_id VARCHAR(128) NOT NULL,
    subject_type VARCHAR(32) NOT NULL,
    subject_id VARCHAR(256) NOT NULL,
    memory_type VARCHAR(32) NOT NULL,
    scope_type VARCHAR(32),
    scope_id VARCHAR(256),
    content TEXT NOT NULL,
    summary TEXT,
    attributes_json JSONB DEFAULT '{}'::jsonb,
    importance_score DOUBLE PRECISION DEFAULT 0.5,
    confidence_score DOUBLE PRECISION DEFAULT 0.5,
    source_count INTEGER DEFAULT 1,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    valid_from TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    valid_to TIMESTAMP WITHOUT TIME ZONE,
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_memory_item_owner_subject
    ON memory_item(owner_id, subject_type, subject_id);
CREATE INDEX IF NOT EXISTS idx_memory_item_status
    ON memory_item(status);
CREATE INDEX IF NOT EXISTS idx_memory_item_type
    ON memory_item(memory_type);
CREATE INDEX IF NOT EXISTS idx_memory_item_updated_at
    ON memory_item(updated_at);
CREATE INDEX IF NOT EXISTS idx_memory_item_attributes_gin
    ON memory_item USING GIN (attributes_json);

COMMENT ON TABLE memory_item IS '长期记忆原子条目表';
COMMENT ON COLUMN memory_item.subject_type IS '主体类型，例如 OWNER/CONTACT/GROUP';
COMMENT ON COLUMN memory_item.memory_type IS '记忆类型，例如 FACT/PROFILE_HINT';
COMMENT ON COLUMN memory_item.attributes_json IS '结构化扩展属性';

CREATE TABLE IF NOT EXISTS memory_evidence (
    id BIGSERIAL PRIMARY KEY,
    memory_id BIGINT NOT NULL,
    evidence_type VARCHAR(32) NOT NULL,
    evidence_id VARCHAR(128) NOT NULL,
    evidence_excerpt TEXT,
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_memory_evidence_memory_id
    ON memory_evidence(memory_id);
CREATE INDEX IF NOT EXISTS idx_memory_evidence_type_id
    ON memory_evidence(evidence_type, evidence_id);

COMMENT ON TABLE memory_evidence IS '长期记忆证据映射表';
COMMENT ON COLUMN memory_evidence.evidence_excerpt IS '用于快速预览的证据摘要';

CREATE TABLE IF NOT EXISTS memory_profile (
    id BIGSERIAL PRIMARY KEY,
    owner_id VARCHAR(128) NOT NULL,
    subject_type VARCHAR(32) NOT NULL,
    subject_id VARCHAR(256) NOT NULL,
    profile_json JSONB DEFAULT '{}'::jsonb,
    source_memory_ids TEXT,
    version INTEGER DEFAULT 1,
    updated_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_memory_profile_subject
    ON memory_profile(owner_id, subject_type, subject_id);

COMMENT ON TABLE memory_profile IS '长期记忆高层画像表';
COMMENT ON COLUMN memory_profile.profile_json IS '聚合画像 JSONB';
