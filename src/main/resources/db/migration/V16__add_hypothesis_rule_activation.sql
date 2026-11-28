-- 假设规则"确认后生效"链路补齐。
--
-- 在此之前，候选规则被主人 APPROVED 之后只是状态变化，不产生真实行为改变。
-- 本迁移为 hypothesis_rule 增加两列，支撑"确认 -> 真正生效 -> 留痕"：
--   activated_at    ：候选被真正提升生效的时间（采纳事实 / 复用路径 / 做梦跟进）。
--   activation_note ：生效动作的中文说明，用于审计与控制台展示；生效失败时记录失败原因，供重试。
--
-- 只加列，不回改历史迁移、不改已有列，保证 Flyway checksum 安全。
-- 新增候选状态 ACTIVATED（已生效）不需要 schema 变更：status 列已是 VARCHAR，取值由应用层约束。

ALTER TABLE hypothesis_rule ADD COLUMN IF NOT EXISTS activated_at TIMESTAMP;
ALTER TABLE hypothesis_rule ADD COLUMN IF NOT EXISTS activation_note TEXT;

COMMENT ON COLUMN hypothesis_rule.activated_at IS '候选被真正提升生效的时间；未生效为空';
COMMENT ON COLUMN hypothesis_rule.activation_note IS '生效动作说明（采纳事实/复用路径/做梦跟进），失败时记录原因供重试';
