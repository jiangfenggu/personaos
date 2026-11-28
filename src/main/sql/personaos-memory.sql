-- ============================================================
-- PersonaOS long-term memory extension
-- ============================================================
-- 该脚本补齐长期记忆一期所需的最小表结构。
-- 当前项目仍保留手工 SQL 初始化路径，所以这里提供独立增量脚本，
-- 便于在还未完全切到 Flyway 的环境中补齐 memory 表。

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

-- Memory recall audit and cross-platform identity mapping.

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

COMMENT ON TABLE memory_recall_log IS '长期记忆召回审计日志，记录一次任务在某个主体、渠道和安全上下文预览下召回了哪些长期记忆';
COMMENT ON COLUMN memory_recall_log.id IS '召回审计记录自增主键，用于治理列表、做梦机制追溯和问题排查';
COMMENT ON COLUMN memory_recall_log.task_id IS '触发本次记忆召回的运行时任务 ID，用于把召回行为追溯到具体任务';
COMMENT ON COLUMN memory_recall_log.owner_id IS 'PersonaOS 主人或租户标识，用于隔离不同主人的长期记忆审计数据';
COMMENT ON COLUMN memory_recall_log.subject_type IS '长期记忆主体类型，例如 OWNER、CONTACT、GROUP 或其他领域主体';
COMMENT ON COLUMN memory_recall_log.subject_id IS '长期记忆系统内部使用的稳定主体 ID，治理接口可按该字段筛选';
COMMENT ON COLUMN memory_recall_log.channel IS '归一化后的消息渠道，例如 wechat 或其他网关渠道';
COMMENT ON COLUMN memory_recall_log.external_id IS '渠道侧原始发送方 ID，用于审计和外部身份映射，不作为长期记忆稳定主键';
COMMENT ON COLUMN memory_recall_log.recalled_memory_ids IS '本次召回命中的 memory_item.id 列表，使用英文逗号分隔；空值表示没有召回到长期记忆';
COMMENT ON COLUMN memory_recall_log.context_preview IS '经过敏感信息过滤并截断后的召回上下文预览，用于调试和治理审计';
COMMENT ON COLUMN memory_recall_log.metadata_json IS '召回过程结构化元数据 JSONB，例如 hasContext、memoryCount、group、strategy、modelVersion';
COMMENT ON COLUMN memory_recall_log.created_at IS '召回审计记录创建时间，治理列表和做梦输入收集会按该字段查询';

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

COMMENT ON TABLE memory_profile IS '长期记忆高层画像表';
COMMENT ON COLUMN memory_profile.profile_json IS '聚合画像 JSONB';
