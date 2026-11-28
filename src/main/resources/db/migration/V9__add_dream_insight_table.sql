-- 把"做梦机制"洞察表纳入 Flyway 版本化迁移。
--
-- 背景：dream_insight 此前只存在于遗留手工脚本 src/main/sql/personaos-dream.sql，
-- 未随其他表迁入 db/migration。结果是只跑 Flyway 的新环境缺这张表，夜间复盘
-- （NightlyDreamJob / DreamInsightService）会在插入时失败。本迁移补齐该表，
-- 让 dream_insight 与其余表一样由 Flyway 统一管理。DDL 与遗留脚本一致。

CREATE TABLE IF NOT EXISTS dream_insight (
    id BIGSERIAL PRIMARY KEY,
    insight_type VARCHAR(64) NOT NULL,
    source_refs JSONB NOT NULL DEFAULT '{}'::jsonb,
    summary TEXT NOT NULL,
    proposed_action JSONB DEFAULT '{}'::jsonb,
    confidence DOUBLE PRECISION DEFAULT 0.5,
    review_status VARCHAR(32) NOT NULL DEFAULT 'PENDING_REVIEW',
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    reviewed_at TIMESTAMP WITHOUT TIME ZONE
);

CREATE INDEX IF NOT EXISTS idx_dream_insight_type ON dream_insight(insight_type);
CREATE INDEX IF NOT EXISTS idx_dream_insight_review_status ON dream_insight(review_status);
CREATE INDEX IF NOT EXISTS idx_dream_insight_created_at ON dream_insight(created_at);
CREATE INDEX IF NOT EXISTS idx_dream_insight_source_refs_gin ON dream_insight USING GIN (source_refs);

COMMENT ON TABLE dream_insight IS '做梦机制洞察表，离线归纳的待复盘建议；不会自动执行';
COMMENT ON COLUMN dream_insight.insight_type IS '洞察类型：TASK_FAILURE_PATTERN/DRAFT_APPROVAL_STUCK/DRAFT_REJECTION_PATTERN/GATEWAY_FAILURE_PATTERN/RECALL_GAP';
COMMENT ON COLUMN dream_insight.review_status IS '人工审核状态：PENDING_REVIEW/APPROVED/REJECTED';
