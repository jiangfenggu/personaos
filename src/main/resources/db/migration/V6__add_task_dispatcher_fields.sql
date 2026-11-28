-- PersonaOS 运行时可恢复化：为 task_snapshot 增加 claim/lease 调度字段。
--
-- 背景：在此之前 TaskWorker 仅从 Redis leftPop 取任务，task_snapshot 只是快照。
-- 一旦 Redis 丢信号或进程在执行中崩溃，READY/RUNNING 任务无人回收，任务会"蒸发"。
-- 本迁移让 PostgreSQL 成为可领取的任务事实源：Dispatcher 扫描 READY 任务并用条件
-- UPDATE 原子 claim，崩溃后通过 lease 过期回收。Redis 退化为唤醒信号。

ALTER TABLE task_snapshot
    -- 执行载荷快照。只有把 payload 也落库，Dispatcher 才能脱离 Redis 重建 TaskMessage。
    ADD COLUMN IF NOT EXISTS payload TEXT,
    -- 调度优先级：1=最高（即时），5=最低（后台）。与 TaskMessage.priority 对齐。
    ADD COLUMN IF NOT EXISTS priority INTEGER,
    -- 失败重试次数。与 TaskMessage.retryCount 对齐，避免 Redis 丢失后 Dispatcher 从 DB 恢复时重试预算被重置。
    ADD COLUMN IF NOT EXISTS retry_count INTEGER DEFAULT 0,
    -- 计划执行时间。为空表示立即可执行；用于将来定时/延迟任务。
    ADD COLUMN IF NOT EXISTS scheduled_at TIMESTAMP WITHOUT TIME ZONE,
    -- 当前持有租约的执行者标识（worker / dispatcher 实例）。
    ADD COLUMN IF NOT EXISTS claimed_by VARCHAR(128),
    -- 租约到期时间。RUNNING 任务超过该时间未完成且无心跳，视为执行者已死，可被回收。
    ADD COLUMN IF NOT EXISTS lease_expires_at TIMESTAMP WITHOUT TIME ZONE,
    -- 最近心跳时间。长任务执行中刷新，避免被误回收（心跳刷新留待后续）。
    ADD COLUMN IF NOT EXISTS last_heartbeat_at TIMESTAMP WITHOUT TIME ZONE;

-- Dispatcher 扫描可领取任务（status=READY 且租约可用）与回收过期租约（status=RUNNING 且
-- lease_expires_at 已过）都依赖 (status, lease_expires_at)，建复合索引避免全表扫描。
CREATE INDEX IF NOT EXISTS idx_task_snapshot_claimable
    ON task_snapshot (status, lease_expires_at);

COMMENT ON COLUMN task_snapshot.payload IS '任务执行载荷 JSON，用于 Dispatcher 脱离 Redis 重建任务';
COMMENT ON COLUMN task_snapshot.priority IS '调度优先级：1=最高，5=最低';
COMMENT ON COLUMN task_snapshot.retry_count IS '失败重试次数；Dispatcher 从数据库恢复任务时用于重建 TaskMessage.retryCount';
COMMENT ON COLUMN task_snapshot.claimed_by IS '当前持有租约的执行者标识';
COMMENT ON COLUMN task_snapshot.lease_expires_at IS '租约到期时间；RUNNING 超时即可被回收重新领取';
