-- 内容 Agent 产出的内容片段（系统说明模块 5"内容变现流水线"第一步）。
--
-- 当前只落地"选题→中立脚本"这一段：脚本用客观中立提示生成（不用人格，人格仅限社交）。
-- 视频合成（调用视频 MCP）与多平台发布（L3 外部写，必须经审批）是后续阶段，本表先承载脚本。

CREATE TABLE IF NOT EXISTS content_piece (
    id BIGSERIAL PRIMARY KEY,
    topic VARCHAR(256) NOT NULL,
    script TEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'SCRIPT_READY',
    platform VARCHAR(64),
    route VARCHAR(64),
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_content_piece_status ON content_piece(status);
CREATE INDEX IF NOT EXISTS idx_content_piece_created_at ON content_piece(created_at DESC);

COMMENT ON TABLE content_piece IS '内容 Agent 产出片段；当前承载中立口播脚本，视频/发布为后续阶段';
COMMENT ON COLUMN content_piece.status IS '状态：SCRIPT_READY/PENDING_VIDEO/PENDING_PUBLISH/PUBLISHED/FAILED';
COMMENT ON COLUMN content_piece.route IS '生成脚本所用的 AI 模型路由';
