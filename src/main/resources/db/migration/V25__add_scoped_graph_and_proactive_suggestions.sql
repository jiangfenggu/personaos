ALTER TABLE chat_message ADD COLUMN owner_id VARCHAR(128);
ALTER TABLE chat_message ADD COLUMN channel VARCHAR(32);
ALTER TABLE chat_message ADD COLUMN subject_type VARCHAR(32);
ALTER TABLE chat_message ADD COLUMN subject_id VARCHAR(128);
CREATE INDEX idx_chat_subject_time ON chat_message(owner_id,subject_type,subject_id,received_at);
CREATE TABLE knowledge_node (
    id BIGSERIAL PRIMARY KEY,owner_id VARCHAR(128) NOT NULL,node_key VARCHAR(256) NOT NULL,kind VARCHAR(32) NOT NULL,
    label TEXT NOT NULL,subject_type VARCHAR(32) NOT NULL,subject_id VARCHAR(128) NOT NULL,
    UNIQUE(owner_id,node_key),UNIQUE(owner_id,id)
);
CREATE TABLE knowledge_relation (
    id BIGSERIAL PRIMARY KEY,owner_id VARCHAR(128) NOT NULL,source_id BIGINT NOT NULL,target_id BIGINT NOT NULL,
    predicate VARCHAR(64) NOT NULL,status VARCHAR(24) NOT NULL,version BIGINT NOT NULL DEFAULT 1,
    evidence JSONB NOT NULL,origin_key VARCHAR(256) NOT NULL,created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(owner_id,origin_key),FOREIGN KEY(owner_id,source_id) REFERENCES knowledge_node(owner_id,id),
    FOREIGN KEY(owner_id,target_id) REFERENCES knowledge_node(owner_id,id),CHECK(status IN ('PENDING','CONFIRMED','REJECTED','INACTIVE'))
);
CREATE TABLE contact_watch (
    id BIGSERIAL PRIMARY KEY,owner_id VARCHAR(128) NOT NULL,subject_type VARCHAR(32) NOT NULL,subject_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,enabled BOOLEAN NOT NULL DEFAULT TRUE,created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(owner_id,subject_type,subject_id)
);
CREATE TABLE proactive_suggestion (
    id BIGSERIAL PRIMARY KEY,owner_id VARCHAR(128) NOT NULL,kind VARCHAR(32) NOT NULL,dedupe_key VARCHAR(128) NOT NULL,
    title TEXT NOT NULL,goal TEXT NOT NULL,evidence JSONB NOT NULL,status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    version BIGINT NOT NULL DEFAULT 1,task_id VARCHAR(64),created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,decided_at TIMESTAMP,
    UNIQUE(owner_id,dedupe_key),CHECK(status IN ('PENDING','ACCEPTED','DISMISSED'))
);
CREATE INDEX idx_suggestion_owner_status ON proactive_suggestion(owner_id,status,id);
