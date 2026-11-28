-- ============================================================
-- PersonaOS dream insight extension
-- ============================================================
-- 该脚本补齐“做梦机制”第一版所需的洞察表。
-- 命名沿用 src/main/sql 下已有脚本风格：personaos-业务域.sql。
-- dream_insight 只保存离线复盘建议，不会自动修改任务、草稿、记忆或画像。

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

CREATE INDEX IF NOT EXISTS idx_dream_insight_type
    ON dream_insight(insight_type);
CREATE INDEX IF NOT EXISTS idx_dream_insight_review_status
    ON dream_insight(review_status);
CREATE INDEX IF NOT EXISTS idx_dream_insight_created_at
    ON dream_insight(created_at);
CREATE INDEX IF NOT EXISTS idx_dream_insight_source_refs_gin
    ON dream_insight USING GIN (source_refs);

COMMENT ON TABLE dream_insight IS '做梦机制洞察表，保存从任务运行、审批草稿、网关事件和记忆召回日志中离线归纳出的待复盘建议';
COMMENT ON COLUMN dream_insight.id IS '洞察记录自增主键，用于批准、拒绝和审计追溯';
COMMENT ON COLUMN dream_insight.insight_type IS '洞察类型，例如 TASK_FAILURE_PATTERN、DRAFT_APPROVAL_STUCK、DRAFT_REJECTION_PATTERN、GATEWAY_FAILURE_PATTERN、RECALL_GAP';
COMMENT ON COLUMN dream_insight.source_refs IS '生成洞察时使用的源事实引用 JSONB，例如 taskIds、draftIds、eventIds、recallLogIds、from、to';
COMMENT ON COLUMN dream_insight.summary IS '面向主人或维护者展示的中文复盘摘要';
COMMENT ON COLUMN dream_insight.proposed_action IS '建议后续动作 JSONB，第一版只作为人工审核提示，不会被系统自动执行';
COMMENT ON COLUMN dream_insight.confidence IS '规则置信度，范围约定为 0.0 到 1.0，当前由确定性规则给出';
COMMENT ON COLUMN dream_insight.review_status IS '人工审核状态：PENDING_REVIEW、APPROVED、REJECTED；批准只记录结论，不自动执行建议动作';
COMMENT ON COLUMN dream_insight.created_at IS '洞察生成并写入表的时间';
COMMENT ON COLUMN dream_insight.reviewed_at IS '主人或维护者批准、拒绝该洞察的时间';
