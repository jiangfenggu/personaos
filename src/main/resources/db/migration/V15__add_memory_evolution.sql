-- 记忆进化引擎补齐（系统说明模块 8 的“夜间进化”）。
--
-- 本迁移只加列、加表，不回改历史迁移、不改已有列，保证 Flyway checksum 安全。
-- 三块内容：
--   1. memory_item 访问追踪：为“遗忘低访问记忆”提供数据前提。
--   2. hypothesis_rule：频繁模式提炼出的候选规则，默认 PENDING_REVIEW，绝不自动生效。
--   3. memory_evolution_log：每轮进化决策审计，用于回答“为什么这条被合并/遗忘”。

-- 1. 访问追踪：召回命中时累加 access_count 并刷新 last_accessed_at
ALTER TABLE memory_item ADD COLUMN IF NOT EXISTS last_accessed_at TIMESTAMP;
ALTER TABLE memory_item ADD COLUMN IF NOT EXISTS access_count INTEGER NOT NULL DEFAULT 0;
CREATE INDEX IF NOT EXISTS idx_memory_item_last_accessed ON memory_item (last_accessed_at);

COMMENT ON COLUMN memory_item.last_accessed_at IS '最近一次被召回命中的时间，用于遗忘时的访问衰减评分';
COMMENT ON COLUMN memory_item.access_count IS '累计被召回命中次数，用于遗忘时的访问衰减评分';

-- 2. 假设规则候选：频繁行为模式提炼出的待确认规则
-- 程序记忆类候选不绑定单一 owner，用系统占位 '__SYSTEM__'，
-- 保证 owner_id NOT NULL 与 UNIQUE(owner_id, condition_key) 判重都成立。
CREATE TABLE IF NOT EXISTS hypothesis_rule (
    id                  BIGSERIAL PRIMARY KEY,
    owner_id            VARCHAR(64)  NOT NULL,
    rule_type           VARCHAR(32)  NOT NULL,
    condition_key       VARCHAR(512) NOT NULL,
    condition_json      JSONB        NOT NULL DEFAULT '{}'::jsonb,
    action_json         JSONB        NOT NULL DEFAULT '{}'::jsonb,
    evidence_memory_ids TEXT,
    confidence          DOUBLE PRECISION DEFAULT 0.5,
    status              VARCHAR(16)  NOT NULL DEFAULT 'PENDING_REVIEW',
    reviewed_at         TIMESTAMP,
    created_at          TIMESTAMP    NOT NULL DEFAULT now(),
    UNIQUE (owner_id, rule_type, condition_key)
);

CREATE INDEX IF NOT EXISTS idx_hypothesis_rule_owner_status ON hypothesis_rule (owner_id, status);

COMMENT ON TABLE hypothesis_rule IS '进化引擎从频繁模式提炼的候选规则，默认 PENDING_REVIEW，必须主人确认后才可提升为正式规则';
COMMENT ON COLUMN hypothesis_rule.rule_type IS '候选规则类型：FACT_PATTERN（稳定事实）/ PROCEDURAL_PATH（成功执行路径）';
COMMENT ON COLUMN hypothesis_rule.condition_key IS '同一 owner + rule_type 下的候选去重键，避免每晚重复生成同一条候选';
COMMENT ON COLUMN hypothesis_rule.status IS '候选状态：PENDING_REVIEW / APPROVED / REJECTED';

-- 3. 进化决策审计
CREATE TABLE IF NOT EXISTS memory_evolution_log (
    id           BIGSERIAL PRIMARY KEY,
    action       VARCHAR(32)  NOT NULL,
    memory_id    BIGINT,
    detail_json  JSONB        DEFAULT '{}'::jsonb,
    created_at   TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_memory_evolution_log_action ON memory_evolution_log (action);
CREATE INDEX IF NOT EXISTS idx_memory_evolution_log_memory ON memory_evolution_log (memory_id);

COMMENT ON TABLE memory_evolution_log IS '记忆进化决策审计：合并/遗忘/生成候选各留一条，可回溯“为什么这条被处理”';
COMMENT ON COLUMN memory_evolution_log.action IS 'MERGE_EXACT / MERGE_SIMILAR / FORGET / PROPOSE_RULE';
COMMENT ON COLUMN memory_evolution_log.memory_id IS '主记忆 ID：合并保留条 / 被遗忘条 / 候选来源代表记忆';
COMMENT ON COLUMN memory_evolution_log.detail_json IS '决策细节：相似度、retentionScore 分量、被合并 id 列表等';
