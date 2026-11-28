> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 执行计划（2026-06-14 起）

> 配套阅读：`personaos-gap-analysis-2026-06-14.md`（现状真相）。
> 本文是"活 roadmap"：每完成一步就勾掉并更新现状文档。其余历史文档归档，不再作为行动入口。

## 总原则

1. 先把运行时夯到"崩溃不丢任务"，再扩 Agent / RAG / MCP。
2. 不先堆新 Agent，先加深 runtime / agent / provider / context / tool policy 五个 seam（其中后三个已基本完成）。
3. Redis 只做唤醒信号，PostgreSQL 做 claim / lease / run / event 的事实源。
4. 所有外部"动作"必须经过风险策略 → 审批 → 审计，再执行。
5. 优先让系统**对主人产生一次可见价值**（每日复盘），避免长期"只有地基"。

## 阶段总览

| 阶段 | 内容 | 状态 |
|---|---|---|
| P0-A | 现状真相 + 执行计划文档 | ✅ 本轮 |
| P0-B | TaskDispatcher + lease（运行时可恢复） | ✅ 本轮 |
| P0-C | 只读研究 Agent（每日复盘）+ 前端展示 | ✅ 本轮 |
| P1-D | 代码结构整理（消除 handler 残留包） | ✅ 已完成 |
| P1-E | ToolRiskPolicy + ApprovalPolicy（接 MCP 前置安全） | ✅ 已完成 |
| P1-F | 认知阶段二价值评分（异步/带超时，可配置 API/Ollama） | ✅ 已完成 |
| P2-G | pgvector RAG 基座（替代 Chroma，语义召回） | ✅ 已完成（DDL 需手动应用） |
| P2-H | MCP Java 客户端（只读工具先行，复用 ToolGuard） | ✅ 已完成（基座，HTTP 传输未联调） |
| P3-I | 内容 Agent 变现流水线（选题→脚本→视频 MCP→发布） | ⏳ 远期 |

## 本轮交付（A / B / C + 前端）

### B：TaskDispatcher + lease（修复硬伤 1）

目标：即使 Redis 丢信号或进程崩溃，`task_snapshot` 里的 `READY` / 卡死 `RUNNING` 任务仍能被重新领取执行。

落地：
1. **V6 迁移** `V6__add_task_dispatcher_fields.sql`：`task_snapshot` 增加 `payload`、`priority`、`scheduled_at`、`claimed_by`、`lease_expires_at`、`last_heartbeat_at`，并加 `(status, lease_expires_at)` 索引。`payload` 是关键——只有把执行载荷也落库，dispatcher 才能脱离 Redis 重建任务。
2. **`TaskStateMapper`** 增加三条原子 SQL：
   - `claim(...)`：`UPDATE ... SET status='RUNNING', claimed_by, lease_expires_at WHERE task_id=? AND status='READY' AND (lease_expires_at IS NULL OR lease_expires_at < now)` → 返回受影响行数（1 赢 / 0 输）。
   - `findClaimable(now, limit)`：扫 `READY` 且未被租约占用、到达计划时间的任务。
   - `reclaimExpired(now)`：把 `lease_expires_at` 已过期的 `RUNNING` 退回 `READY`。
3. **`TaskSnapshotStore`** 增加 `tryClaim(...)` / `reclaimExpiredLeases(...)`：调用原子 SQL，赢了才补记一条状态流转 + 事件，保持"单写入口 + 审计"不破。
4. **`TaskWorker`** 把 `processTask` 拆成 `markRunningIfReady` + `runClaimed(task)`，两条路径（Redis 快路 / dispatcher 恢复路）共用 `runClaimed`。**不改构造器**，现有 `TaskWorkerTest` 不受影响。
5. **`TaskDispatcher`**（新 `@Scheduled`）：每周期先 `reclaimExpiredLeases`，再 `findClaimable` → `tryClaim` → 赢了交 `worker.runClaimed`。
6. **`RuntimeProperties.Dispatcher`** 配置：`enabled` / `scanIntervalMs` / `leaseSeconds` / `batchSize`。
7. 测试：`TaskDispatcherTest`（claim 赢/输分支）、`TaskSnapshotStore.tryClaim` 契约测试。**真·多进程原子性需 Testcontainers + Postgres 集成测试**，列为残留风险。

### C：只读研究 Agent（每日复盘，第一个产出价值的 Agent）

目标：验证多 Agent lane，同时让系统**第一次主动给主人一份每日复盘**。严格只读（L1），不发消息、不写外部系统、零审批。

落地：
1. `TaskTypes.RESEARCH_DAILY_REVIEW`。
2. **`DailyReviewService`**：复用 `DreamInputCollector.collect(from,to)` 拿运行事实，零 LLM 生成中立日报（失败任务数、卡死草稿、被拒草稿、网关失败、记忆召回缺口 + Top 明细），落 `research_report` 表。
3. **`ResearchReport`** 实体 + `ResearchReportMapper` + **V7 迁移** `research_report` 表。
4. **`ResearchAgentWorker implements AgentWorker`**：descriptor `lane=research, risk=L1_READ_ONLY, requiresApproval=false`；`run()` 调 `DailyReviewService` 并返回 `done(summary)`。这是第三个 Agent，证明 `AgentDescriptor` + dispatcher 能承载多 lane。
5. **`DailyResearchJob`**（`@Scheduled`，cron `personaos.research.cron` 默认 07:00）→ `TaskQueue` 入队 `RESEARCH_DAILY_REVIEW`，走完整 worker/dispatcher → ResearchAgentWorker 路径（端到端验证）。
6. **`ResearchController`**：`GET /api/research/daily/latest`、`GET /api/research/daily?date=`。
7. 测试：`DailyReviewServiceTest`（给定事实快照→日报含正确计数）、`ResearchAgentWorkerTest`（路由→落库→done）。

诚实边界：本轮研究 Agent 的"研究"= 对**系统内部运行事实**的每日复盘。设计里的**外部信息感知**（网页/RSS/热点/知识图谱）是下一层，需等 P2-H 的只读 MCP / RAG 到位后接入。

### 前端（配合 C）

- `frontend/src/lib/api.ts` 增加 `getLatestDailyReview()`。
- App 增加"今日复盘"卡片/页签，展示最新 `research_report` 的 summary + 明细计数。这是本轮对主人可见的价值。
- 任务列表若已有，透出新的 `claimed_by` / `lease_expires_at` 字段（运行时可观测）。

## P1-D：代码结构整理（建议作为独立 PR）

现状没有想象中乱——最大的一处（`TaskWorker` 里的 `OWNER_COMMAND` 内联分支）已在近期重构中移除。剩余"乱"集中在三点：

1. **`handler` 残留包**：`ConversationContextManager`、`JsonMapTypeHandler`、`RedisJsonHelper`、`handler/wechat/MessageConverter` 四个文件职责不一，是社交链路迁出 `handler.wechat` 后的残留。
2. **`wechat` 包职责混杂**：controller + mapper + service + gateway client 混在一处。
3. **顶层包偏多**（20 个），`model/pojo/wechat/ChatMessage` 这类嵌套过深。

目标包结构（建议）：

```
com.personaos
├── runtime/        任务状态机、队列、dispatcher、审计、查询
├── agent/          各 Agent worker + descriptor
├── ai/             provider 抽象 + 各 adapter + router
├── cognition/      三阶段决策 + 规则
├── security/       SecurityFilter/Aspect + RiskLevel + (将来)ToolRiskPolicy
├── memory/         longterm + procedural
├── context/        ContextAssembler + 压缩
├── dream/          运营复盘洞察
├── research/       研究 Agent 服务 + 日报（本轮新增）
├── approval/       草稿审批
├── channel/        统一发送通道 + 各平台 adapter（wechat/telegram/feishu 收敛到此）
├── persona/        人格（仅社交 Agent 可见）
├── owner/          主人身份
├── infra/          JsonMapTypeHandler、RedisJsonHelper 等技术工具（由 handler 迁入）
├── model/          DTO/enum/pojo（拍平 pojo/wechat 这类深嵌套）
└── config/         拆分后的各 *Properties
```

为什么单独 PR：移动 137 个文件中的包会牵动大量 import；当前环境缺 PostgreSQL/Redis，无法跑全量集成测试，只能 `mvn -DskipTests compile` 验证。把重构与功能改动混在一起，一旦编译/行为异常难以定位。建议顺序：先合入 B/C（功能），再单独做一次"纯移动、零行为变更"的重构 PR，每移动一个包就编译一次。

## P1-E：ToolRiskPolicy（接 MCP 前置）
`RiskLevel` 枚举已存在。补 `ToolRiskPolicy`（动作→风险等级）、`ApprovalPolicy`（高风险强制草稿审批）、`ToolCallAuditStore`。L3 工具必须进审批，L4 默认拒绝，所有 tool call 写 `task_event`。

## P1-F：认知阶段二价值评分
在 `CognitionEngine` 外做异步评分服务，调 `OllamaProvider`（已有），带超时；失败走保守默认；结果写 `task_event`。不要在安全决策同步链里裸调 LLM。

## 推荐执行顺序与验收

| 顺序 | 任务 | 验收 |
|---:|---|---|
| 1 | B Dispatcher+lease | 两 dispatcher 并发只一个 claim 成功；Redis 清空后 READY 仍被执行；lease 过期可重领 |
| 2 | C 研究 Agent | 入队 RESEARCH_DAILY_REVIEW → 落 research_report → 前端可见日报 |
| 3 | D 结构整理 | 纯移动、零行为变更、编译通过、测试不减 |
| 4 | E ToolRiskPolicy | L3 进审批、L4 拒绝、tool call 有事件 |
| 5 | F 价值评分 | LLM 超时不挂死主链路、评分可审计 |
| 6 | G pgvector RAG | 语义召回有预算与引用审计 |
| 7 | H 只读 MCP | tools/list 可发现、只读工具直接审计执行 |

## 残留风险（本轮已知未覆盖）

1. 多进程 claim 原子性只有单元契约测试，缺 Testcontainers 真并发集成测试。
2. dispatcher 恢复的任务 `retryCount` 从 0 起算（无独立持久化），极端情况下重试预算略宽松，可接受。
3. LangGraph4j 已决策暂不启用；当前断点续跑由 PersonaOS 自研运行时和
   `task_checkpoint` 承担，未来是否接入见
   [ADR](../../adr/2026-07-05-runtime-langgraph4j-decision.md)。
4. 研究 Agent 仅覆盖内部运行事实，外部信息感知未接。

## 第二轮交付（P1-E / P1-F / P2-G）

### P1-E：ToolRiskPolicy + ApprovalPolicy（接 MCP 前置安全）
`com.personaos.security.tool` 包：`ToolGuard.authorize(ToolCallRequest)` 串起 `ToolRiskPolicy`（工具→风险，配置 `personaos.tool.risk-overrides`，未知工具默认 L3 需审批）+ `ApprovalPolicy`（风险→ALLOW/REQUIRE_APPROVAL/DENY）+ `ToolCallAuditStore`（每次裁决写 `tool_call_audit`，V8）。这是接 MCP / 执行 Agent 前的动作级安全骨架；当前只裁决+审计，不实际执行工具。

### P1-F：认知阶段二价值评分
`ValueScoringService` 接入 `CognitionEngine` 阶段二。**默认关闭**（`personaos.cognition.value-scoring.enabled=false`，行为同"直接通过"）；启用后：provider 可配置（`api` 默认走 active 云端 / `ollama` 本地），异步带超时（默认 2s），**失败/超时/无法解析一律 fail-open 放行**，绝不因评分服务抖动丢弃正常消息。复用已有 `AiRouterService`，不在安全链里裸调 LLM。

### P2-G：pgvector RAG 基座
`com.personaos.rag` 包：`EmbeddingProvider`（`placeholder` 默认非语义占位 / `ollama` 真语义）+ `EmbeddingService` 选择器 + `RagService.ingest/search`（pgvector `::vector` 写入、`<=>` 余弦检索）+ `RagController`。默认关闭。

**⚠️ pgvector 启动安全**：建表 DDL 故意放在 `db/optional/rag_pgvector.sql`，**不在自动 Flyway 路径**。原因：`CREATE EXTENSION vector` 在未装 pgvector 的服务器上会让 Flyway 启动失败、拖垮整个应用。MyBatis 启动只解析不执行 SQL，故 RAG 相关 bean 加载无害。启用步骤：装 pgvector → 手动执行该脚本 → `personaos.rag.enabled=true`。

### 本轮残留风险
1. mapper 原子 SQL（claim/reclaim）与 pgvector SQL（`::vector` / `<=>`）只在 Spring 启动时解析、单测不执行，**未经真实 DB 运行验证**——需连 PostgreSQL（含 pgvector）跑一次确认。
2. 嵌入默认是占位器（非语义），真正语义检索需配 Ollama `nomic-embed-text` 或后续接入云端 embedding。
3. RAG 尚未与 `ContextAssembler` 整合（检索结果还没作为 ContextBlock 注入 prompt），这是 P2-G 的下一步。
4. 价值评分的 prompt/打分策略是最简版，未加载系统说明里的"价值权重向量"（隐私 0.95 等），后续可细化。

## 第三轮交付（修坑 + RAG 接入 + MCP）

### 修坑：dream_insight 漏迁 Flyway
`dream_insight` 此前只在遗留 `src/main/sql/personaos-dream.sql`、未进 Flyway，只跑 Flyway 的新环境会让夜间复盘插入失败。已补 `V9__add_dream_insight_table.sql`。遗留 `src/main/sql/*.sql` 现已被 V1–V9 完全覆盖，建议归档。

### RAG → 主链路（让 RAG 真正产生价值）
`RagService.searchAsContextBlocks()` 把向量检索结果转成 `ContextBlock`；`SocialReplyPipeline` 在召回阶段（启用时）把 RAG 块并入长期记忆块，一起进 `ContextOptimizer` 压缩、注入草稿 prompt。**默认关闭**（`personaos.rag.enabled=false` 时行为不变），**失败 fail-open**（RAG 出错不阻断回复）。

### P2-H：MCP 只读客户端基座
新增 `mcp` 包：`McpToolService.callTool()` **每次强制经 `ToolGuard` 裁决**——只读(L0/L1)放行执行、写(L2/L3 含未登记)拦截需审批、危险(L4)拒绝，回填 `tool_call_audit`。`McpToolRegistry` 聚合各 server 的 `tools/list` 并路由；`HttpJsonRpcMcpTransport` 走 JSON-RPC over HTTP。`McpController` 暴露 `/api/mcp/tools`、`/call`。默认关闭。

这就把上一轮的 `ToolGuard` 真正接到了工具调用路径上，落实"只读先行、写操作后置"。

### 本轮残留风险
1. `HttpJsonRpcMcpTransport` 的 JSON-RPC 报文按 MCP 规范编写，但**无可用 server 联调，未经真实运行验证**。
2. 写/危险工具当前是"拦截不执行"——真实的审批草稿生成 + L1/L2/L3 执行隔离（Docker 沙箱）仍未做。
3. RAG 注入用占位嵌入时无语义相似度；真正语义检索仍需配 Ollama + pgvector（见第二轮残留风险）。
