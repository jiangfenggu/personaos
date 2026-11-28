-- Separate immutable review decisions from recoverable action attempts.
ALTER TABLE dream_insight
    ADD COLUMN action_status VARCHAR(32) NOT NULL DEFAULT 'NOT_REQUESTED',
    ADD COLUMN action_outcome VARCHAR(32),
    ADD COLUMN action_detail TEXT,
    ADD COLUMN action_affected INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN action_rule_id BIGINT,
    ADD COLUMN action_token VARCHAR(36),
    ADD COLUMN action_deadline TIMESTAMP WITHOUT TIME ZONE,
    ADD COLUMN action_attempts INTEGER NOT NULL DEFAULT 0;

-- Preserve all historic rows; duplicate pending reminders are superseded, not rejected by a fictitious human.
WITH ranked AS (
    SELECT id, row_number() OVER (PARTITION BY insight_type, summary ORDER BY id) AS position
    FROM dream_insight WHERE review_status = 'PENDING_REVIEW'
)
UPDATE dream_insight SET review_status = 'SUPERSEDED'
WHERE id IN (SELECT id FROM ranked WHERE position > 1);
CREATE UNIQUE INDEX uk_dream_pending_summary ON dream_insight(insight_type, summary)
    WHERE review_status = 'PENDING_REVIEW';

-- Recover known candidate results without generating another candidate or replaying a historic safe action.
UPDATE dream_insight d SET action_status = 'SUCCEEDED', action_outcome = 'CANDIDATE_CREATED',
    action_rule_id = h.id, action_detail = '已关联升级前生成的候选规则'
FROM hypothesis_rule h
WHERE d.review_status = 'APPROVED' AND h.owner_id = '__SYSTEM__' AND h.rule_type = 'DREAM_INSIGHT'
  AND h.condition_key = 'dream|' || d.insight_type || '|' || d.id;
UPDATE dream_insight SET action_status = 'LEGACY_REVIEW', action_detail = '历史动作结果未知，需人工核查后显式重试'
WHERE review_status = 'APPROVED' AND action_status = 'NOT_REQUESTED';
CREATE INDEX idx_dream_action_recovery ON dream_insight(action_status, action_deadline)
    WHERE review_status = 'APPROVED' AND action_status IN ('PENDING', 'RUNNING');

COMMENT ON COLUMN dream_insight.review_status IS '审核：PENDING_REVIEW/APPROVED/REJECTED；SUPERSEDED 为升级去重保留记录';
COMMENT ON COLUMN dream_insight.action_status IS '动作：NOT_REQUESTED/PENDING/RUNNING/SUCCEEDED/FAILED/LEGACY_REVIEW';
COMMENT ON COLUMN dream_insight.action_token IS '当前尝试的 fencing token，旧尝试不得回填新结果';
