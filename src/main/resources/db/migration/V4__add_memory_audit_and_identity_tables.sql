-- PersonaOS long-term memory governance additions.
-- Adds recall audit and cross-platform identity mapping.

CREATE TABLE IF NOT EXISTS memory_recall_log (
    id BIGSERIAL PRIMARY KEY,
    task_id VARCHAR(128),
    owner_id VARCHAR(128) NOT NULL,
    subject_type VARCHAR(32) NOT NULL,
    subject_id VARCHAR(256) NOT NULL,
    channel VARCHAR(32),
    external_id VARCHAR(256),
    recalled_memory_ids TEXT,
    context_preview TEXT,
    metadata_json JSONB DEFAULT '{}'::jsonb,
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_memory_recall_log_task
    ON memory_recall_log(task_id);
CREATE INDEX IF NOT EXISTS idx_memory_recall_log_subject
    ON memory_recall_log(owner_id, subject_type, subject_id);
CREATE INDEX IF NOT EXISTS idx_memory_recall_log_created_at
    ON memory_recall_log(created_at);
CREATE INDEX IF NOT EXISTS idx_memory_recall_log_metadata_gin
    ON memory_recall_log USING GIN (metadata_json);

COMMENT ON TABLE memory_recall_log IS 'Long-term memory recall audit log';
COMMENT ON COLUMN memory_recall_log.recalled_memory_ids IS 'Comma-separated memory_item ids used in this recall';

CREATE TABLE IF NOT EXISTS external_identity (
    id BIGSERIAL PRIMARY KEY,
    owner_id VARCHAR(128) NOT NULL,
    subject_type VARCHAR(32) NOT NULL,
    subject_id VARCHAR(256) NOT NULL,
    channel VARCHAR(32) NOT NULL,
    external_id VARCHAR(256) NOT NULL,
    display_name VARCHAR(256),
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_external_identity_owner_channel_external
    ON external_identity(owner_id, channel, external_id);
CREATE INDEX IF NOT EXISTS idx_external_identity_subject
    ON external_identity(owner_id, subject_type, subject_id);
CREATE INDEX IF NOT EXISTS idx_external_identity_status
    ON external_identity(status);

COMMENT ON TABLE external_identity IS 'Maps platform-specific ids to stable memory subjects';
