-- ============================================================
-- PersonaOS approval extension
-- ============================================================
-- 该脚本补齐人工审批草稿表。
-- draft_message 是审批流的持久化记录，Redis 只作为活跃审批命令的 TTL 缓存。
-- 做梦机制也会读取该表，用于发现草稿审批卡住和草稿反复被拒绝的模式。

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

CREATE INDEX IF NOT EXISTS idx_draft_message_task_id
    ON draft_message(task_id);
CREATE INDEX IF NOT EXISTS idx_draft_message_status
    ON draft_message(status);
CREATE INDEX IF NOT EXISTS idx_draft_message_expires_at
    ON draft_message(expires_at);
CREATE INDEX IF NOT EXISTS idx_draft_message_channel_to_id
    ON draft_message(channel, to_id);

COMMENT ON TABLE draft_message IS '审批草稿持久化表，保存需要主人批准、拒绝或编辑后发送的候选消息';
COMMENT ON COLUMN draft_message.draft_id IS '草稿主键，由审批服务生成，用于主人审批命令和接口查询';
COMMENT ON COLUMN draft_message.task_id IS '产生该草稿的运行时任务 ID，用于把审批结果回写到任务状态和事件流';
COMMENT ON COLUMN draft_message.channel IS '消息发送渠道，例如 wechat 或其他网关渠道';
COMMENT ON COLUMN draft_message.to_id IS '目标收件人的渠道侧 ID';
COMMENT ON COLUMN draft_message.to_name IS '目标收件人的展示名称，可为空';
COMMENT ON COLUMN draft_message.original_content IS '触发审批前的原始候选内容，用于审计和对比';
COMMENT ON COLUMN draft_message.draft_content IS '等待主人审批的草稿内容，批准时默认发送该内容';
COMMENT ON COLUMN draft_message.status IS '草稿状态，例如 PENDING、APPROVED、REJECTED、EDITED、EXPIRED';
COMMENT ON COLUMN draft_message.created_at IS '草稿创建时间';
COMMENT ON COLUMN draft_message.expires_at IS '草稿审批截止时间，做梦机制会据此发现超时仍待审批的草稿';
COMMENT ON COLUMN draft_message.approved_at IS '主人批准草稿的时间，仅批准路径写入';
COMMENT ON COLUMN draft_message.handled_at IS '草稿被批准、拒绝、编辑或过期补偿处理的时间';
COMMENT ON COLUMN draft_message.execution_path IS '草稿后续执行路径或补偿路径，用于区分人工批准、编辑发送、拒绝或过期处理';
