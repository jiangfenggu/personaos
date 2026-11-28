> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 代码导航地图（中文）

> 目的：项目现在 174 个 Java 类、约 26 个包。这份文件是"地图"——先看主链路图建立全局感，再用包索引表定位，最后查逐包详解。**你和 AI 都从这里入手**，避免在文件树里迷路。
> 维护：新增/移动包或类时，回来更新对应行。日期：2026-06-19。

## 目录
1. [三张主链路图](#一三张主链路图)（先看这个）
2. [分层总览](#二分层总览)
3. [包索引总表](#三包索引总表)
4. [逐包详解](#四逐包详解)
5. [核心跨包调用关系](#五核心跨包调用关系)
6. [数据存储 → 谁写入](#六数据存储--谁写入)
7. [配置索引](#七配置索引)
8. [我想做 X，看哪些类](#八我想做-x看哪些类)

---

## 一、三张主链路图

### 链路 1：微信消息 → 草稿 → 主人审批（业务主线）
```
HTTP POST /api/wechat/message (WechatMessageDTO)
  │  @SecureCheck 切面 → SecurityAspect → MessageConverter 转 IncomingMessage → SecurityFilter.check()
  ▼
WechatController
  ├─ OwnerCommandDetector.isOwnerCommand()?
  │     是 → TaskQueue.submitImmediate(OWNER_COMMAND)   // 高优队列
  │     否 → TaskQueue.submitSocialReply(SOCIAL_REPLY)  // 普通队列
  ▼
TaskQueue.push: 先写 task_snapshot(QUEUED→READY) 再推 Redis（HTTP 立即返回，异步）
  ▼
TaskWorker / TaskDispatcher 领取 → 按 taskType 匹配 AgentWorker
  ├─ SOCIAL_REPLY  → SocialAgentWorker → SocialMessageHandler → SocialReplyPipeline:
  │      SecurityFilter → ChatMessageService 落库 → CognitionEngine.decide()
  │      → EnvironmentProvider + 长期记忆召回 → ContextOptimizer 压缩
  │      → PersonaService 拼人格 prompt → AiRouterService.chat() 生成草稿
  │      → DraftService.saveDraftAndNotify() → 任务进入 SUSPENDED/AWAITING_APPROVAL
  └─ OWNER_COMMAND → OwnerCommandAgentWorker → DraftService.handleOwnerCommand("y/n/e <id>")
         y: MessageDeliveryService 发送给好友 → DONE  | n: FAILED | e: 改写后发送 → DONE
```

### 链路 2：任务调度双路径（运行时内核，崩溃可恢复）
```
快路（Redis 唤醒）：TaskWorker.pollLoop → queue.poll() → tryClaim(原子 READY→RUNNING) → runClaimed()
恢复路（DB 扫描）：TaskDispatcher.scanLoop → reclaimExpiredLeases()（回收崩溃留下的过期 RUNNING）
                                          → findClaimable() → tryClaim() → worker.runClaimed()
两路共用 TaskSnapshotStore.tryClaim() 原子 claim（行级锁）→ 同一任务只会被执行一次
重试次数持久化：TaskWorker 失败重投后写 task_snapshot.retry_count；TaskDispatcher 从 DB 恢复时还原 TaskMessage.retryCount
状态写入唯一入口：TaskSnapshotStore.updateStatus() → TaskTransitionPolicy 校验白名单
                  → 写 task_snapshot + task_state_transition(审计) + task_event(事实流)
```

### 链路 3：长期记忆 + 上下文压缩（草稿质量的支撑）
```
入站消息 → MemorySubjectResolver(身份/主体) → ExplicitFactExtractor(规则提取事实)
        → SensitiveMemoryFilter(脱敏) → MemoryItem + MemoryEvidence(事实+证据可追溯)
        → MemoryProfileProjector / ContactProfileAnalyzer → MemoryProfile(画像)
草稿生成前：LongTermMemoryService.buildContextForMessage() → ContextBlock
        → ContextAssembler.assembleParts() → ContextOptimizer.optimize()（四级水位线压缩）
        → OptimizedContext.prompt() 注入 system prompt
离线复盘：[每天 03:30] DreamInputCollector 读 task_run/task_event/draft_message/memory_recall_log
        → DreamEngine 规则分析 → DreamInsight(待人工审核洞察)
```

---

## 二、分层总览

| 层 | 包 | 一句话定位 |
|---|---|---|
| 入口/通道 | `wechat` `telegram` `feishu` `channel` `model` `annotation` | 外部消息进出系统的适配层，统一成 `IncomingMessage` / 统一 `MessageChannel` 外发 |
| 安全 | `security` `security/tool` `mcp` | 消息级过滤（三关）+ 动作级工具裁决 + MCP 客户端（只读先行） |
| 运行时内核 | `runtime` `agent` | 任务队列、可恢复调度、状态机、Agent 分发 |
| 认知决策 | `cognition` | 三阶段决策（硬规则 / 价值评分 / 经验检索） |
| AI 与上下文 | `ai` `context` `rag` | 多模型路由、上下文压缩、向量检索 |
| 记忆 | `memory` `memory/longterm` | 程序记忆（IF-THEN）+ 长期记忆（事实/证据/画像） |
| 社交与人格 | `social` `persona` | 社交回复编排 + 人格/环境 prompt（人格仅在此使用） |
| 审批与主人 | `approval` `owner` | 草稿 y/n/e 审批 + 主人跨平台身份 |
| 专职 Agent | `research` `dream` | 每日复盘 + 夜间运营洞察 |
| 基础设施 | `config` `infra` | 配置绑定 + MyBatis 类型处理 |

---

## 三、包索引总表

| 包 | 类数 | 职责 | 关键类（入口） |
|---|--:|---|---|
| `runtime` | 23 | 任务队列、可恢复调度、状态机、审计 | `TaskQueue` `TaskWorker` `TaskDispatcher` `TaskSnapshotStore` |
| `agent` | 8 | Agent 抽象与四个实现 | `AgentWorker` `SocialAgentWorker` `ResearchAgentWorker` `ContentAgentWorker` |
| `cognition` | 8 | 三阶段决策引擎 + 四条规则 | `CognitionEngine` `ValueScoringService` |
| `ai` | 11 | 多模型路由 + provider 适配 | `AiRouterService` `AiProvider` `OllamaProvider` |
| `context` | 15 | 四级水位线上下文压缩 | `ContextOptimizer` `ContextAssembler` |
| `rag` | 9 | pgvector 向量检索（替代 Chroma） | `RagService` `EmbeddingService` |
| `memory` | 3 | 程序记忆（IF-THEN 执行模板） | `ProceduralMemoryService` |
| `memory/longterm` | 24 | 长期记忆：事实/证据/画像/召回审计/身份/夜间进化 | `LongTermMemoryService` `MemoryGovernanceService` `MemoryEvolutionService` |
| `dream` | 11 | 夜间运营复盘 → 洞察候选 | `DreamEngine` `DreamInsightService` |
| `security` | 3 | 消息级安全过滤 + 风险枚举 | `SecurityFilter` `SecurityAspect` `RiskLevel` |
| `security/tool` | 9 | 动作级工具裁决 + 审计（被 MCP/执行 Agent 复用） | `ToolGuard` `ToolRiskPolicy` `ApprovalPolicy` |
| `mcp` | 11 | MCP 客户端：工具发现 + ToolGuard 把关调用 + 人工审批队列 | `McpToolService` `McpToolRegistry` `ToolApprovalService` |
| `social` | 2 | 社交回复编排（薄壳 + 深模块） | `SocialMessageHandler` `SocialReplyPipeline` |
| `persona` | 3 | 人格 prompt + 环境信息（仅社交可用） | `PersonaService` `EnvironmentProvider` |
| `approval` | 4 | 草稿 y/n/e 审批 + 超期补偿 | `DraftService` `OwnerCommandDetector` |
| `owner` | 1 | 主人跨平台身份 | `OwnerIdentityService` |
| `channel` | 6 | 统一外发通道抽象 + 路由 | `MessageDeliveryService` `MessageChannel` |
| `wechat` | 7 | 微信入站/出站/聊天持久化 | `WechatController` `WechatGatewayClient` |
| `telegram` `feishu` | 1+1 | 通道骨架（未启用会抛异常） | `TelegramMessageChannel` `FeishuMessageChannel` |
| `research` | 5 | 研究 Agent 每日复盘 | `DailyReviewService` `DailyResearchJob` |
| `content` | 4 | 内容 Agent：选题入队 + 中立脚本生成，不自动发布 | `ContentController` `ContentPipelineService` |
| `model` | 5 | 统一数据模型/枚举 | `IncomingMessage` |
| `config` | 9 | 配置绑定 | `PersonaProperties` 等 8 个 `*Properties` + `MybatisPlusConfig` |
| `infra` | 1 | MyBatis JSON 类型处理 | `JsonMapTypeHandler` |
| `annotation` | 1 | `@SecureCheck` 注解 | `SecureCheck` |

---

## 四、逐包详解

### 运行时内核

**`runtime`** — 任务队列、可恢复调度、状态机、审计。
- `TaskQueue` — 任务创建入口 + Redis List 队列；先落 `task_snapshot` 再推 Redis（HIGH/NORMAL 双优先级），初始化 `retry_count=0`。
- `TaskWorker` — Redis 快路执行器；轮询 → 原子 claim → 匹配 `AgentWorker` → 执行 → 回写状态/重试；失败重投时同步 `task_snapshot.retry_count`。
- `TaskDispatcher` — DB 恢复路；后台线程回收过期租约 + 扫描 READY 原子领取，交 `TaskWorker.runClaimed()`；从 `task_snapshot.retry_count` 还原 `TaskMessage.retryCount`。
- `TaskSnapshotStore` — **状态机唯一写入口**；含原子 `tryClaim`/`reclaimExpiredLeases`/`updateRetryCount`，每次状态写经 `TaskTransitionPolicy` 校验并记审计+事件。
- `TaskTransitionPolicy` — 状态流转白名单（防非法跳转）。`TaskStatus`/`TaskStep` — 生命周期状态/业务步骤枚举。`TaskTypes` — 任务类型常量。
- `TaskState`/`TaskRun`/`TaskEvent`/`TaskStateTransition` — 四张表实体（快照/执行尝试/事件流/流转日志）。对应 `*Mapper` 为数据访问。
- `TaskRunStore` — 运行记录开/关。`TaskEventStore` — 事件写入（payload→JSONB）。`TaskQueryService`+`controller/TaskQueryController` — 只读查询（`GET /api/tasks/{id}` `/runs` `/events`）。
- `LongTaskEngine` — **当前未被生产主链路使用的遗留兼容入口**；微信入口、内容任务、研究定时任务都走 `TaskQueue` → `TaskWorker`/`TaskDispatcher` → `AgentWorker`。本类仅保留作旧长任务迁移参考，新代码不要扩展或调用；如临时使用也必须经 `tryClaim`。`TaskMessage` — Redis 队列消息体。`TaskNotFoundException`。

**`agent`** — Agent 抽象与实现，调度层只依赖 `AgentWorker` 接口。
- `AgentWorker` — 接口：`descriptor()` / `supports()` / `run()`。`AgentDescriptor` — 元信息（lane、支持类型、并发、风险、是否需审批）。`AgentRunResult` — 统一返回（status/step/reason/draftId）。`TaskRunContext` — 执行上下文。
- `SocialAgentWorker`（SOCIAL_REPLY→`SocialMessageHandler`）/ `OwnerCommandAgentWorker`（OWNER_COMMAND→`DraftService`）/ `ResearchAgentWorker`（RESEARCH_DAILY_REVIEW→`DailyReviewService`，只读 L1）/ `ContentAgentWorker`（CONTENT_PRODUCTION→`ContentPipelineService`，只生成脚本）。

### 认知决策

**`cognition`** — 三阶段决策，零 LLM 到有限 AI 渐进。
- `CognitionEngine` — 主入口：阶段1 Easy Rules 硬规则短路 → 阶段2 价值评分 → 阶段3 程序记忆经验检索。
- `DecisionContext` — 规则引擎的"事实"对象（发送者/内容/群私/信任级别）。
- `ValueScoringService` — 阶段2：异步带超时调 AI 打 0-1 分，**失败/超时 fail-open 放行**，provider 可配置（API/Ollama），默认关闭。
- `rules/`：`OwnerDirectApproveRule`(主人直通) > `FinancialKeywordRule`(金融挂起) > `GroupMessageRule`(群只读) > `DangerousOperationRule`(危险挂起)，按优先级短路。

### AI 与上下文

**`ai`** — 多模型路由 + provider 适配，业务只调 `AiRouterService`。
- `AiRouterService` — 按配置/路由提示选 provider，失败 fallback。`AiProvider` — provider 接口。`ClaudeService`/`DeepSeekService`/`OllamaProvider` — 三个适配器（Ollama 兼具 chat+embedding 能力声明）。
- `AiRequest`/`AiChatResult` — 请求/结果。`AiCapability`(CHAT/EMBEDDING/...)/`PrivacyLevel`/`QualityTier` — 枚举。`AiProviderController` — 列出 provider。

**`context`** — 四级水位线（TIER_0~3）上下文压缩，保护用户消息与关键片段。
- `ContextOptimizer` — 压缩主引擎：按 token 预算依次 snip→replace→summarize，跨轮复用替换缓存。`ContextAssembler` — 组装/适配（`ContextBlock`→`ContextPart`），社交链路入口。
- `ContextBudget`(预算/水位线) `ContextPart`/`ContextBlock`(片段) `OptimizedContext`(结果) `ContextReplacement`(替换) `ContextSummarizer`(摘要接口，默认空实现可注入 LLM)。
- 枚举：`CompressionTier` `ProtectionLevel`(STRICT/BUDGETED/...) `Compressibility`(NONE/SNIP/REPLACE/SUMMARIZE) `ContextPartKind` `ReplacementType`。`ReplacementCacheStore`/`InMemoryReplacementCacheStore` — 替换缓存。

**`rag`** — pgvector 向量检索（替代设计里的 Chroma），默认关闭。
- `RagService` — ingest（嵌入→`::vector` 入库）/ search（嵌入→`<=>` 余弦检索）。`EmbeddingService` — 按配置选 provider。
- `EmbeddingProvider` 接口 + `PlaceholderEmbeddingProvider`(默认，确定性占位非语义) + `OllamaEmbeddingProvider`(本地语义 nomic-embed-text)。`RagDocument`/`RagDocumentMapper`(手写向量 SQL)/`RagSearchResult`/`RagController`(`/api/rag/*`，未启用返 503)。
- ⚠️ 建表 DDL 在 `db/optional/rag_pgvector.sql`（**不在自动 Flyway 路径**，防止未装 pgvector 时启动失败）。

### 记忆

**`memory`** — 程序记忆（IF-THEN 执行模板）。
- `ProceduralMemoryService` — 记录复杂任务经验、更新置信度（成功+0.05/失败-0.10）、查最佳路径（排除短对话/主人命令）。`ProceduralMemory`(实体)/`ProceduralMemoryMapper`。

**`memory/longterm`** — 可审计长期记忆（M0 证据 / M2 事实 / M4 画像）。
- 编排：`LongTermMemoryService` — 提炼事实→解析主体→提取偏好→脱敏→写事实→挂证据→重建画像；召回生成上下文。
- 治理：`MemoryGovernanceService` + `controller/MemoryGovernanceController`（`/api/memory/*` 列表/改状态/身份管理）。
- 组件：`MemorySubjectResolver`(主体解析) `ExplicitFactExtractor`(规则提取事实) `MemoryProfileProjector`(画像聚合) `ContactProfileAnalyzer`(关系/兴趣/风格推断) `SensitiveMemoryFilter`(敏感拦截) `MemoryRecallLogStore`(召回审计) `MemoryEvolutionService`(同主体/类型/作用域内去重和低价值软过期) `ProfessionalPersonalityClient`(可选外部人格分析)。
- 模型：`MemoryItem`(原子事实) `MemoryProfile`(画像) `MemoryEvidence`(证据) `MemoryRecallLog`(召回日志) `MemorySubject`(主体坐标) `ExternalIdentity`(跨平台身份映射) + 各 `*Mapper`。`MemoryNotFoundException`。

### 专职 Agent

**`research`** — 研究 Agent 每日复盘（只读、零 AI）。
- `DailyResearchJob`(每天 07:00 入队) → `ResearchAgentWorker` → `DailyReviewService`(复用 `DreamInputCollector` 聚合运行事实→中立日报→落 `research_report`)。`ResearchController`(`/api/research/daily/*`)/`ResearchReport`/`ResearchReportMapper`。

**`content`** — 内容 Agent 起步链路：选题 → 中立脚本。
- `ContentController` — `POST /api/content/produce` 只归一化选题并入队 `CONTENT_PRODUCTION`，空选题用“今日热点”，过长选题裁剪到 120 字符；查询接口读取已生成内容。
- `ContentAgentWorker` → `ContentPipelineService` — 异步生成客观中立脚本并落 `content_piece(status=SCRIPT_READY)`；视频合成和外部发布不在此自动执行，后续必须走 MCP/工具审批。

**`dream`** — 夜间运营复盘 → 洞察候选（确定性规则，待人工审核，不自动执行）。
- `NightlyDreamJob`(每天 03:30) → `DreamInsightService`(编排+去重+落库) → `DreamInputCollector`(读 task_run/task_event/draft_message/memory_recall_log) → `DreamEngine`(5 类规则：失败模式/审批卡住/拒绝模式/网关故障/召回缺口)。
- `DreamInsight`(实体)/`DreamInput`(快照)/`DreamInsightType`/`DreamReviewStatus`(枚举)/`DreamController`(`/api/dream/*`)/`DreamInsightMapper`/`DreamInsightNotFoundException`。

### 安全

**`security`** — 消息级三关 + 风险枚举。
- `SecurityFilter` — 总开关→长度→注入词黑名单→白名单→群消息策略（主人绕过白名单）。`SecurityAspect` — `@SecureCheck` AOP 切面（HTTP 入口）。`RiskLevel` — L0~L4 五级。

**`security/tool`** — 动作级工具裁决（接 MCP / 执行 Agent 前置）。
- `ToolGuard` — 闸门：串 `ToolRiskPolicy`(工具→风险，未知默认 L3) + `ApprovalPolicy`(风险→ALLOW/REQUIRE_APPROVAL/DENY，L4 拒绝) + `ToolCallAuditStore`(写 `tool_call_audit`)。
- `ToolCallRequest`/`ToolAuthorization`/`ToolDecision`/`ToolCallAudit`/`ToolCallAuditMapper`。

**`mcp`** — MCP 客户端基座（默认关闭，**只读先行**，写操作进入人工审批）。
- `McpToolService` — 核心：每次 `callTool` **强制先过 `ToolGuard`**——只读(L0/L1)放行执行、写(L2/L3 含未登记)拦截需审批、危险(L4)拒绝，并回填审计结果。需审批时把 `tool_call_audit.id` 写入 `pending_tool_call.audit_id`，保证主人批准/拒绝后能回填原审计。
- `ToolApprovalService` — 工具审批队列：`requestApproval` 写 `pending_tool_call`；`approve` 批准后经 transport 执行并把审计结果写为 `APPROVED_EXECUTED`/`APPROVED_FAILED`/`APPROVED_TOOL_NOT_FOUND`；`reject` 写 `REJECTED_BY_OWNER`。
- `McpController` — HTTP 调试/管理面；启用 MCP 后所有 `/api/mcp/*` 请求必须携带 `X-PersonaOS-Approval-Token`，令牌来自 `personaos.mcp.approval-token`。
- `McpTransport`(接口) + `HttpJsonRpcMcpTransport`(JSON-RPC over HTTP，⚠️未经真实 server 验证) + `McpTransportProvider`(按 `personaos.mcp.servers` 建传输)。`McpTool`/`McpToolResult`(发现/结果)。

### 社交与人格

**`social`** — 社交回复编排（薄壳 + 深模块）。
- `SocialMessageHandler` — 薄壳：先判主人命令，普通消息交给 pipeline，返回 `HandleResult`。
- `SocialReplyPipeline` — 深模块完整链：SecurityFilter → `ChatMessageService` 落库 → `CognitionEngine.decide()` → 环境组装 → 长期记忆召回 → `ContextOptimizer` 压缩 → `PersonaService`+`AiRouterService` 生成 → `DraftService.saveDraftAndNotify()`。

**`persona`** — 人格/环境 prompt（**仅社交链路可用，人格隔离**）。
- `PersonaService`(构建社交 system prompt) `EnvironmentProvider`(日期/天气/节假日/新闻，带缓存) `controller/PersonaMaskController`(`/api/persona/masks`)。

### 审批与主人

**`approval`** — 草稿 y/n/e 审批 + 超期补偿。
- `DraftService` — 保存草稿（Redis 短存 + PG 落库）并通知主人；处理 y/n/e；定时扫描过期草稿补偿任务状态。`OwnerCommandDetector` — 识别 y/n/e 指令（校验主人身份）。`DraftMessage`/`DraftMessageMapper`。

**`owner`** — `OwnerIdentityService`：主人默认通道、各通道主人 ID、是否主人（回退旧微信配置）。

### 入口/通道与基础设施

**`channel`** — 统一外发抽象。`MessageDeliveryService`(按 channel 路由) `MessageChannel`(接口) `AbstractDisabledChannel`(未启用骨架) `OutboundMessageRequest`/`OutboundMessageResult`/`MessageChannelException`。
**`wechat`** — `WechatController`(入站 HTTP) `WechatGatewayClient`(出站，`MessageChannel` 实现，发给 Python 网关) `MessageConverter`(DTO→IncomingMessage) `ChatMessageService`/`ChatContextService`/`ConversationContextManager`(聊天落库/历史/Redis 上下文) `ChatMessageMapper`。
**`telegram`/`feishu`** — `TelegramMessageChannel`/`FeishuMessageChannel`：通道骨架，启用条件不满足时抛明确异常。
**`model`** — `IncomingMessage`(内部统一入站) `WechatMessageDTO` `ChatMessage` `MessageType`/`SenderType` 枚举。
**`config`** — 10 个配置类（见[配置索引](#七配置索引)），含后台管理令牌、MCP、RAG、运行时等配置。
**`infra`** — `JsonMapTypeHandler`(Map↔JSONB)。**`annotation`** — `@SecureCheck`。

---

## 五、核心跨包调用关系

1. **入口 → 调度**：`WechatController`(@SecureCheck→`SecurityAspect`→`SecurityFilter`) → `OwnerCommandDetector` → `TaskQueue` → `TaskSnapshotStore`(PG) + Redis。
2. **调度 → Agent**：`TaskWorker`/`TaskDispatcher` 共用 `TaskSnapshotStore.tryClaim()` 原子领取 → `resolveHandler()` 按 taskType 匹配 `AgentWorker` → `run()`。
3. **社交深链**：`SocialReplyPipeline` 串联 `SecurityFilter`→`ChatMessageService`→`CognitionEngine`→`EnvironmentProvider`/`PersonaService`→`LongTermMemoryService`→`ContextOptimizer`→`AiRouterService`→`DraftService`。
4. **认知 → AI/记忆**：`CognitionEngine` 阶段2 `ValueScoringService`→`AiRouterService`；阶段3→`ProceduralMemoryService`。
5. **审批 → 外发**：`DraftService`→`MessageDeliveryService`→`MessageChannel`(`WechatGatewayClient`/...) 通知主人与好友。
6. **身份校验**：`OwnerCommandDetector`/`DraftService`/`SocialReplyPipeline` 都依赖 `OwnerIdentityService`。
7. **复盘闭环**：运行时写 `task_run`/`task_event`/`draft_message`/`memory_recall_log` → `DreamInputCollector` 读取 → `DreamEngine`/`DailyReviewService` 产出洞察与日报。
8. **工具前置（MCP）**：任何工具执行前先 `ToolGuard.authorize()` 拿裁决；需要审批时 `pending_tool_call.audit_id` 关联原始 `tool_call_audit`，审批后回填最终结果。HTTP 管理面还必须带 `X-PersonaOS-Approval-Token`。
9. **后台管理入口**：`content`、`dream`、`memory governance`、`rag` 的 HTTP 管理面先过 `AdminHttpGuard`，请求头是 `X-PersonaOS-Admin-Token`，配置项是 `personaos.admin.token`。
10. **配置注入**：各 provider/服务读对应 `*Properties`（`ai`→`PersonaProperties`，`cognition`→`CognitionProperties`，`tool`→`ToolSecurityProperties`，`rag`→`RagProperties`，`runtime`→`RuntimeProperties`）。

---

## 六、数据存储 → 谁写入

| 表 / 存储 | 内容 | 主要写入方 | 迁移 |
|---|---|---|---|
| `task_snapshot` | 任务最新快照（含 claim/lease/payload/retry_count） | `TaskSnapshotStore` | V1, V6 |
| `task_state_transition` | 状态流转审计 | `TaskSnapshotStore` | V1 |
| `task_run` / `task_event` | 执行尝试 / 事件流 | `TaskRunStore` / `TaskEventStore` | V2 |
| `chat_message` | 聊天历史 | `ChatMessageService` | V1 |
| `procedural_memory` | IF-THEN 执行模板 | `ProceduralMemoryService` | V1 |
| `memory_item`/`memory_evidence`/`memory_profile` | 长期记忆事实/证据/画像 | `LongTermMemoryService` | V3 |
| `memory_recall_log`/`external_identity` | 召回审计 / 跨平台身份 | `MemoryRecallLogStore` / 解析器 | V4 |
| `draft_message` | 草稿 + 审批历史 | `DraftService` | V5 |
| `research_report` | 每日复盘 | `DailyReviewService` | V7 |
| `dream_insight` | 运营洞察 | `DreamInsightService` | V9（已补迁，原先仅在遗留 SQL） |
| `tool_call_audit` | 工具裁决审计；审批链路会回填最终执行/拒绝结果 | `ToolCallAuditStore`、`ToolApprovalService` | V8 |
| `pending_tool_call` | 待人工审批工具调用，含 `audit_id` 关联原始审计 | `ToolApprovalService` | V10 |
| `content_piece` | 内容 Agent 产出的中立脚本；只到 SCRIPT_READY，不代表已发布 | `ContentPipelineService` | V11 |
| `rag_document` | RAG 向量片段 | `RagService` | **db/optional 手动** |
| Redis | 任务队列信号 / 草稿短存 / 会话上下文 | `TaskQueue` / `DraftService` / `ConversationContextManager` | — |

> 不变量：Redis 只是调度信号，**状态真值永远在 PostgreSQL**；任务可从 `task_snapshot` 的 READY 恢复。
>
> ℹ️ **遗留 DDL**：`src/main/sql/*.sql` 是早期手工建表脚本，已被 Flyway V1–V11 覆盖（含原先遗漏的 `dream_insight`，已由 V9 补迁）。这些遗留脚本现已是冗余，建议归档以免与 Flyway 迁移漂移。

---

## 七、配置索引

| 配置类 | YAML 前缀 | 管什么 |
|---|---|---|
| `PersonaProperties` | `personaos` | AI(Claude/DeepSeek/Ollama)、人格、主人身份、微信/Telegram/飞书、草稿 TTL、画像分析 |
| `AdminProperties` | `personaos.admin` | 后台管理令牌 `token`，对应请求头 `X-PersonaOS-Admin-Token` |
| `RuntimeProperties` | `personaos.runtime` | Worker 线程池 + Dispatcher 扫描间隔/租约/批量 |
| `CognitionProperties` | `personaos.cognition` | 阶段2 价值评分 开关/provider/阈值/超时 |
| `ToolSecurityProperties` | `personaos.tool` | 工具→风险映射 + 默认风险 |
| `MemoryProperties` | `personaos.memory` | 长期记忆夜间进化开关、cron、遗忘阈值 |
| `McpProperties` | `personaos.mcp` | MCP server 列表、总开关、HTTP 管理令牌 `approval-token` |
| `RagProperties` | `personaos.rag` | RAG 开关/topK/嵌入 provider/维度 |
| `SecurityProperties` | `personaos.security` | 安全开关/白名单/黑名单/长度 |
| `MybatisPlusConfig` | — | 分页拦截器（PostgreSQL） |

---

## 八、我想做 X，看哪些类

- **改任务状态机 / 调度** → `runtime/TaskSnapshotStore` `TaskTransitionPolicy` `TaskDispatcher` `TaskWorker`
- **加一个新 Agent** → 实现 `agent/AgentWorker`（参考 `ResearchAgentWorker`），加 `TaskTypes` 常量，**不要**改 `TaskWorker`
- **改社交回复逻辑** → `social/SocialReplyPipeline`（深链）；薄壳在 `SocialMessageHandler`
- **改 AI 路由 / 加模型** → `ai/AiRouterService` + 新 `AiProvider` 实现
- **改/调价值评分** → `cognition/ValueScoringService` + `config/CognitionProperties`
- **改安全规则** → 消息级 `security/SecurityFilter` + `cognition/rules/*`；动作级 `security/tool/ToolRiskPolicy`+`ApprovalPolicy`
- **改草稿审批 / y-n-e** → `approval/DraftService` + `OwnerCommandDetector`
- **做长期记忆 / 画像** → `memory/longterm/LongTermMemoryService`（编排）+ `MemoryGovernanceService`（治理）
- **改上下文压缩** → `context/ContextOptimizer` + `ContextBudget`
- **做 RAG / 向量检索** → `rag/RagService` + `EmbeddingService`（先装 pgvector、跑 `db/optional/rag_pgvector.sql`）
- **加新消息平台** → 实现 `channel/MessageChannel`（参考 `wechat/WechatGatewayClient`），入站参考 `WechatController`
- **看任务跑了什么 / 排障** → `runtime/TaskQueryController`(`/api/tasks/*`) + `dream`(洞察) + `research`(日报)
- **改 MCP 工具审批** → `mcp/McpToolService` + `mcp/ToolApprovalService` + `mcp/McpController` + `security/tool/ToolGuard` + `tool_call_audit`/`pending_tool_call`

---

> 约定速记：状态写入只走 `TaskSnapshotStore`；外发只走 `MessageDeliveryService`；AI 只走 `AiRouterService`；人格只在 `social`/`persona` 链路；mapper 命名 `XxxMapper`，服务 `XxxService`/`XxxStore`，配置 `XxxProperties`。
