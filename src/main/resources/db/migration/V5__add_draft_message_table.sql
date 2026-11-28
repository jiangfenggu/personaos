CREATE TABLE IF NOT EXISTS draft_message (
    draft_id VARCHAR(64) PRIMARY KEY,
    task_id VARCHAR(64),
    channel VARCHAR(32) NOT NULL,
    to_id VARCHAR(128) NOT NULL,
    to_name VARCHAR(255),
    original_content TEXT,
    draft_content TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    approved_at TIMESTAMP WITHOUT TIME ZONE,
    handled_at TIMESTAMP WITHOUT TIME ZONE,
    execution_path VARCHAR(128)
);

CREATE INDEX IF NOT EXISTS idx_draft_message_task_id ON draft_message(task_id);
CREATE INDEX IF NOT EXISTS idx_draft_message_status ON draft_message(status);
CREATE INDEX IF NOT EXISTS idx_draft_message_expires_at ON draft_message(expires_at);
CREATE INDEX IF NOT EXISTS idx_draft_message_channel_to_id ON draft_message(channel, to_id);

COMMENT ON TABLE draft_message IS 'Durable draft approval records. Redis is only a TTL cache for active approval commands.';
