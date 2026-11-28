-- 内容 Agent 编排字段。
--
-- V11 首次建表时只承载“选题 -> 脚本”。不要回改已经存在的 V11 迁移，否则会造成
-- Flyway checksum 不一致。本迁移专门负责为旧库和新库补齐视频审批、发布审批、
-- 外部结果链接和更新时间字段；IF NOT EXISTS 让重复执行保持幂等。

ALTER TABLE content_piece ADD COLUMN IF NOT EXISTS video_url TEXT;
ALTER TABLE content_piece ADD COLUMN IF NOT EXISTS publish_url TEXT;
ALTER TABLE content_piece ADD COLUMN IF NOT EXISTS video_pending_id BIGINT;
ALTER TABLE content_piece ADD COLUMN IF NOT EXISTS publish_pending_id BIGINT;
ALTER TABLE content_piece ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP;

COMMENT ON COLUMN content_piece.video_url IS '视频合成工具返回的视频 URL 或资产标识';
COMMENT ON COLUMN content_piece.publish_url IS '发布工具返回的公开 URL 或发布记录标识';
COMMENT ON COLUMN content_piece.video_pending_id IS '视频生成工具审批记录 ID';
COMMENT ON COLUMN content_piece.publish_pending_id IS '发布工具审批记录 ID';
