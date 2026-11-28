> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# 架构评审复核与修复结论（2026-07-26）

本文固化对 2026-07-25 架构评审（`architecture-review-20260725-012849.html`，5 个深化候选）的
逐项代码复核结论，以及当日完成的修复。复核方式：4 个并行审查（runtime 生命周期 / MCP 审批与发现 /
AI gateway / 全库未完成项盘点），每项结论均落到 文件:行号。

## 一、评审候选复核结论

| 候选 | 评审判断 | 复核结论（修复前） |
|---|---|---|
| C01 Runtime lifecycle（P0） | 生命周期写入分散、无原子提交 | **属实**。全项目 `@Transactional` 命中数为 0；`TaskSnapshotStore.persist` 的 snapshot/transition/event 三写各自提交；`TaskWorker.markRetryOrFailed` 先推 Redis 后写 DB |
| C02 多步编排（P1） | LongTaskEngine 废弃、无真实编排 | **属实但部分过时**。LongTaskEngine 已 `@Deprecated`（2026-07-07）且无生产调用方；内容 lane 已有 checkpoint 手工编排；缺 plan state、依赖、审批后自动续跑 |
| C03 MCP 审批（P0，release gate） | 审批无鉴权、TOCTOU、绕过 ToolGuard | **属实**。`approvalToken` 默认空串时 approve 全放行（测试甚至固化了该行为）；approve 是 SELECT-then-act，并发可重复执行外部写工具；"批准即授权"是文档化设计但挡不住挂起期间的策略收紧。终态审计与 content 域 continuation 已存在（此项评审过时） |
| C04 MCP 发现（P1） | 每次调用全量 tools/list、错误压扁 | **属实**。无任何缓存；server 宕机被折叠成 "tool not found"，且会把已批准的审批永久打成 FAILED |
| C05 Gateway health（P1/P2） | 计数丢更新、key 入 URL、失败伪装文本 | **属实**。`recordSuccess/recordFailure` 是读改写；Gemini key 拼 URL query；AI 全链失败返回兜底文案当正常结果，下游 `LlmContextSummarizer` 已出现字符串匹配兜底文案的补丁代码 |

### 盘点补充发现

- CLAUDE.md 三处 TODO 过时：价值评分已实现（默认关闭）、OWNER_COMMAND 已迁移 `OwnerCommandAgentWorker`、
  任务 ID 已改全 UUID（草稿 ID 仍 6 位，有意为之）。
- docker-compose 仍挂载遗留 `src/main/sql/personaos.sql` 到 initdb，与 Flyway V1-V16 分叉，
  照文档部署会冲突。
- 7 月 5 日后的全部工作（docs 重组、记忆进化、执行入口、Landing 页等）均未 commit。

## 二、2026-07-26 已完成的修复

### C03 MCP 审批安全（本次修复）

- `McpController`：门禁拆两级。只读端点（status/tools/pending）保持宽松；**变更端点
  （call/approve/reject）走 `guardMcpMutation`，token 未配置一律 403**（`MCP_APPROVAL_TOKEN_REQUIRED`）。
- `ToolApprovalService.approve/reject`：先用 `PendingToolCallMapper.claimPending` 条件 UPDATE
  （`WHERE status='PENDING'`）原子占位到 `EXECUTING`，抢不到直接返回"已处理"——并发重复执行的
  TOCTOU 窗口关闭。
- approve 执行前复验 `ToolRiskPolicy` + `ApprovalPolicy`：挂起期间被升级为 L4 的工具拒绝执行，
  审计写 `APPROVED_BUT_DENIED_BY_POLICY`。
- 状态机新增 `EXECUTING` 中间态（PENDING → EXECUTING → EXECUTED/FAILED）。

### C04 MCP 发现（本次修复）

- `McpToolRegistry` 加 TTL 快照缓存（`personaos.mcp.discovery-cache-ttl-seconds`，默认 60s，
  0 = 恢复实时发现），提供 `invalidate()`。
- 新增 `ToolLookupResult` 三态（FOUND / NOT_FOUND / UNAVAILABLE）：全部 server 发现失败时
  返回 UNAVAILABLE 而不是"工具不存在"。
- `McpToolService`：UNAVAILABLE 审计写 `SERVER_UNAVAILABLE`（不再冒充 NOT_FOUND）。
- `ToolApprovalService`：UNAVAILABLE 时 `releaseToPending` 回滚占位，审批保持可重试，
  不再永久作废。

### C01 Runtime 生命周期（本次修复）

- `TaskSnapshotStore`：`save`/`tryClaim`/`reclaimExpiredLeases`/`updateStatus`（两个重载）/
  `markReady`/`markBlocked`/`archive` 加 `@Transactional`——snapshot + transition + event
  同事务提交（event 写失败仍 best-effort 吞掉，不回滚状态机）。
- 新增 `prepareRetry(taskId, retryCount, reason)`：重试记账 + READY 置位一个事务完成。
- `TaskWorker.markRetryOrFailed` 顺序反转为 **DB 先行、Redis 仅作唤醒信号**：
  先 `prepareRetry` 落库，再 `TaskQueue.pushRetry` 推 Redis；推送失败只 warn，
  Dispatcher 的 DB 扫描兜底。`TaskQueue.requeue` 拆分为 `canRetry` + `pushRetry`。

### C05 Gateway health（本次修复）

- `AiGatewayEndpointMapper` 新增原子 SQL：`recordSuccessAtomically`（计数自增+失败清零+关熔断）、
  `recordFailureAtomically`（`UPDATE ... RETURNING failure_count`）、
  `openCircuitIfThresholdReached`（条件开熔断，与并发成功清零不冲突）。
- `GeminiProvider`：key 从 URL query 移到 `x-goog-api-key` 请求头。
- `AiChatResult` 增加 `success` 字段（`ok()`/`failure()` 工厂）；`AiRouterService` 两处兜底改
  failure；`LlmContextSummarizer` 删除 `FALLBACK_REPLY_MARKERS` 字符串匹配改判 `success()`；
  `ContentPipelineService` 脚本生成失败抛异常不落库；`ValueScoringService` 失败走保守放行；
  `SocialReplyPipeline` 失败文案进草稿可接受（主人会看到）但补了 warn 留痕。

### 配置与文档（本次修复）

- docker-compose 移除遗留 SQL 挂载，建表统一 Flyway。
- CLAUDE.md 三处过时事项更新。

### 验证

`mvn test`：**292 通过 / 0 失败 / 1 跳过**（Docker 集成测试，本机无 Docker）。

## 三、遗留事项（未修，后续处理）

| 事项 | 优先级 | 说明 |
|---|---|---|
| 多步编排模块 | P0 | 见 `multi-step-orchestration-design-2026-07-26.md` 设计方案 |
| 审批事件可靠投递（outbox） | P1 | `publishDecision` 仍是同步进程内事件，监听器失败即丢；审批后任务不自动续跑 |
| webhook 签名 / owner 身份 | P1（对外前 P0） | `fromId` 仍可伪造；`AdminHttpGuard` 空 token 放行同族问题 |
| provider 共享 HTTP client | P2 | Gemini/Ollama 仍 per-request new OkHttpClient；无共享 bean |
| 前端：假设确认 UI、执行入口 UI | P1 | 后端接口已就绪（`MemoryGovernanceController`、`ExecutionController`） |
| pending_id 索引、decided_by 字段 | P2 | content_piece 的 pending_id 无索引；pending_tool_call 缺审批人字段 |
| RAG 真实 embedding / 内容真实 MCP / Telegram 入站 | P2 | 均为默认关闭或占位实现 |
