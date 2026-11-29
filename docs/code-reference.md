# PersonaOS 代码、接口与数据库参考

核对日期：2026-11-05。本文提供定位索引，设计语义见 [整体设计](system-design.md)，
当前缺口见 [项目进度](project-status.md)。路径相对仓库根目录，链接可直接定位源码。

新增教学入口：[十章 Agent 开发教程](learning/README.md)。

## 1. 开发入口

| 场景 | 首先查看 |
| --- | --- |
| 应用启动 | [PersonaOsApplication](../src/main/java/com/personaos/PersonaOsApplication.java)、[pom.xml](../pom.xml) |
| 微信消息 | [WechatController](../src/main/java/com/personaos/wechat/controller/WechatController.java)、[WechatIngressFilter](../src/main/java/com/personaos/security/WechatIngressFilter.java)、[SocialMessageHandler](../src/main/java/com/personaos/social/SocialMessageHandler.java) |
| 社交回复 | [SocialReplyPipeline](../src/main/java/com/personaos/social/SocialReplyPipeline.java)、[PersonaService](../src/main/java/com/personaos/persona/PersonaService.java)、[CognitionEngine](../src/main/java/com/personaos/cognition/CognitionEngine.java) |
| 任务调度 | [TaskQueue](../src/main/java/com/personaos/runtime/TaskQueue.java)、[TaskWorker](../src/main/java/com/personaos/runtime/TaskWorker.java)、[TaskDispatcher](../src/main/java/com/personaos/runtime/TaskDispatcher.java) |
| 任务接收与请求键 | [TaskSubmissionStore](../src/main/java/com/personaos/runtime/TaskSubmissionStore.java)、[TaskSubmissionMapper](../src/main/java/com/personaos/runtime/TaskSubmissionMapper.java)、[HTTP 错误](../src/main/java/com/personaos/runtime/TaskSubmissionAdvice.java)、[前端请求键](../frontend/src/lib/useSubmissionKey.ts) |
| 状态与租约 | [TaskSnapshotStore](../src/main/java/com/personaos/runtime/TaskSnapshotStore.java)、[TaskStateMapper](../src/main/java/com/personaos/runtime/TaskStateMapper.java)、[TaskTransitionPolicy](../src/main/java/com/personaos/runtime/TaskTransitionPolicy.java) |
| 执行尝试与断点 | [TaskRunStore](../src/main/java/com/personaos/runtime/TaskRunStore.java)、[TaskEventStore](../src/main/java/com/personaos/runtime/TaskEventStore.java)、[TaskCheckpointStore](../src/main/java/com/personaos/runtime/TaskCheckpointStore.java) |
| 静态计划 | [PlanDefinitionRegistry](../src/main/java/com/personaos/orchestration/PlanDefinitionRegistry.java)、[PlanExecutor](../src/main/java/com/personaos/orchestration/PlanExecutor.java)、[PlanStore](../src/main/java/com/personaos/orchestration/PlanStore.java) |
| Agent 合约 | [AgentWorker](../src/main/java/com/personaos/agent/AgentWorker.java)、[AgentDescriptor](../src/main/java/com/personaos/agent/AgentDescriptor.java)、[TaskRunContext](../src/main/java/com/personaos/agent/TaskRunContext.java)、[AgentRunResult](../src/main/java/com/personaos/agent/AgentRunResult.java) |
| 草稿与主人命令 | [DraftService](../src/main/java/com/personaos/approval/service/DraftService.java)、[DraftMessageMapper](../src/main/java/com/personaos/approval/mapper/DraftMessageMapper.java)、[OwnerCommandAgentWorker](../src/main/java/com/personaos/agent/OwnerCommandAgentWorker.java) |
| 工具安全 | [ToolGuard](../src/main/java/com/personaos/security/tool/ToolGuard.java)、[ApprovalPolicy](../src/main/java/com/personaos/security/tool/ApprovalPolicy.java)、[ToolRiskPolicy](../src/main/java/com/personaos/security/tool/ToolRiskPolicy.java) |
| MCP 调用与恢复 | [McpToolService](../src/main/java/com/personaos/mcp/McpToolService.java)、[ToolApprovalService](../src/main/java/com/personaos/mcp/ToolApprovalService.java)、[ToolApprovalStore](../src/main/java/com/personaos/mcp/ToolApprovalStore.java)、[ToolApprovalRecoveryJob](../src/main/java/com/personaos/mcp/ToolApprovalRecoveryJob.java) |
| MCP 发现与协议 | [McpToolRegistry](../src/main/java/com/personaos/mcp/McpToolRegistry.java)、[HttpJsonRpcMcpTransport](../src/main/java/com/personaos/mcp/HttpJsonRpcMcpTransport.java)、[McpArguments](../src/main/java/com/personaos/mcp/McpArguments.java) |
| 内容业务 | [ContentPipelineService](../src/main/java/com/personaos/content/ContentPipelineService.java)、[ContentToolApprovalListener](../src/main/java/com/personaos/content/ContentToolApprovalListener.java)、[ContentApprovalReconcileJob](../src/main/java/com/personaos/content/ContentApprovalReconcileJob.java) |
| 研究业务 | [DailyReviewService](../src/main/java/com/personaos/research/DailyReviewService.java)、[RssResearchSource](../src/main/java/com/personaos/research/RssResearchSource.java)、[ResearchController](../src/main/java/com/personaos/research/ResearchController.java) |
| 模型路由 | [AiRouterService](../src/main/java/com/personaos/ai/AiRouterService.java)、[AiProvider](../src/main/java/com/personaos/ai/AiProvider.java) |
| 中转池 | [AiGatewayAdminController](../src/main/java/com/personaos/ai/gateway/AiGatewayAdminController.java)、[GatewayPoolAiProvider](../src/main/java/com/personaos/ai/gateway/GatewayPoolAiProvider.java)、[GatewayEndpointSelector](../src/main/java/com/personaos/ai/gateway/GatewayEndpointSelector.java)、[SecretCryptoService](../src/main/java/com/personaos/security/SecretCryptoService.java) |
| 事实与画像 | [LongTermMemoryService](../src/main/java/com/personaos/memory/longterm/service/LongTermMemoryService.java)、[MemorySubjectResolver](../src/main/java/com/personaos/memory/longterm/service/MemorySubjectResolver.java)、[MemoryProfileProjector](../src/main/java/com/personaos/memory/longterm/service/MemoryProfileProjector.java) |
| 记忆事务边界 | [MemoryFactStore](../src/main/java/com/personaos/memory/longterm/service/MemoryFactStore.java)、[MemoryEvolutionStore](../src/main/java/com/personaos/memory/longterm/service/MemoryEvolutionStore.java)；提取/网络在事务外，事实/证据/画像共提交 |
| 记忆治理与生效 | [MemoryGovernanceService](../src/main/java/com/personaos/memory/longterm/service/MemoryGovernanceService.java)、[HypothesisRuleService](../src/main/java/com/personaos/memory/longterm/service/HypothesisRuleService.java)、[RuleActivationService](../src/main/java/com/personaos/memory/longterm/service/RuleActivationService.java) |
| 经验与进化 | [ProceduralMemoryService](../src/main/java/com/personaos/memory/ProceduralMemoryService.java)、[MemoryEvolutionService](../src/main/java/com/personaos/memory/longterm/service/MemoryEvolutionService.java)、[JsonStringTypeHandler](../src/main/java/com/personaos/infra/JsonStringTypeHandler.java) |
| 上下文 | [ContextAssembler](../src/main/java/com/personaos/context/ContextAssembler.java)、[ContextOptimizer](../src/main/java/com/personaos/context/ContextOptimizer.java)、[LlmContextSummarizer](../src/main/java/com/personaos/ai/LlmContextSummarizer.java) |
| RAG | [RagService](../src/main/java/com/personaos/rag/RagService.java)、[EmbeddingService](../src/main/java/com/personaos/rag/EmbeddingService.java)、[可选 SQL](../src/main/resources/db/optional/rag_pgvector.sql) |
| 梦境 | [DreamInputCollector](../src/main/java/com/personaos/dream/DreamInputCollector.java)、[DreamEngine](../src/main/java/com/personaos/dream/DreamEngine.java)、[DreamInsightService](../src/main/java/com/personaos/dream/DreamInsightService.java)、[DreamActionExecutor](../src/main/java/com/personaos/dream/DreamActionExecutor.java) |
| 前端 | [App.tsx](../frontend/src/App.tsx)、[OperationsPanels.tsx](../frontend/src/OperationsPanels.tsx)、[API](../frontend/src/lib/api.ts)、[类型](../frontend/src/lib/types.ts)、[Vite](../frontend/vite.config.ts) |

## 2. HTTP 接口清单

此表列出当前业务 Controller 的映射，不是 OpenAPI schema；字段约束与错误响应以源码为准。
新增目标提交、草稿治理与计划审核 API。任务状态只能通过对应业务命令推进，不提供任意状态修改。
微信消息入队临时失败返回 503；提交键格式错误/冲突沿用 400/409。
既有安全策略拦截仍可能返回 200 文案，调用方只有收到正文 `success` 才确认已接收入队。
独立 Windows 网关的接口与发送回执见 [网关契约](../services/wechat-gateway/README.md#http-契约)。

权限标记：

- **管理**：`X-PersonaOS-Admin-Token`，AdminHttpGuard；任务/面具/Provider/研究读取由 SensitiveQueryFilter 前置调用。
- **审批**：`X-PersonaOS-Approval-Token`，MCP 读取及变更统一门禁。
- **网关**：`X-PersonaOS-Gateway-Token`，WechatIngressFilter。
- **未鉴权**：当前 Controller 未接令牌门禁，表示实现现状，并非推荐公开部署。

浏览器可通过控制台登录会话使用管理与审批权限；变更请求需要 `X-PersonaOS-CSRF`。
既有脚本的独立令牌头继续有效。显式本机免令牌仅限 dev 与回环绑定，详见运行说明。

| 方法 | 路径 | 用途 | 权限 |
| --- | --- | --- | --- |
| GET | `/api/console/session` | 查询登录模式、权限与已认证会话 CSRF | 无凭据时仅返回未登录状态 |
| POST | `/api/console/session` | 验证管理及可选审批令牌，建立会话 | 登录凭据与来源检查 |
| DELETE | `/api/console/session` | 退出控制台会话 | 有效会话写入需 CSRF |
| GET | `/api/wechat/health` | 存活文本 | 未鉴权 |
| POST | `/api/wechat/message` | 接收微信消息 | 网关 |
| GET | `/api/tasks` | 任务过滤与列表 | 管理 |
| GET | `/api/tasks/{taskId}` | 任务详情 | 管理 |
| GET | `/api/tasks/{taskId}/runs` | 执行尝试 | 管理 |
| GET | `/api/tasks/{taskId}/events` | 事件审计 | 管理 |
| GET | `/api/tasks/{taskId}/checkpoints` | 业务断点 | 管理 |
| GET | `/api/persona/masks` | 配置面具列表 | 管理 |
| GET | `/api/ai/providers` | Provider 可配置状态 | 管理 |
| POST | `/api/execution/tool-call` | 提交工具任务 | 管理 |
| GET | `/api/mcp/status` | 开关与发现状态 | 审批 |
| GET | `/api/mcp/tools` | 工具清单 | 审批 |
| GET | `/api/mcp/pending` | 待批记录 | 审批 |
| POST | `/api/mcp/call` | 经安全链发起调用 | 审批 |
| POST | `/api/mcp/approve` | 批准指定记录 | 审批 |
| POST | `/api/mcp/reject` | 拒绝指定记录 | 审批 |
| GET | `/api/mcp/recovery` | 执行中/未知结果列表 | 审批 |
| POST | `/api/mcp/reconcile` | 带执行 token 核对 | 审批 |
| POST | `/api/content/produce` | 创建内容生产任务 | 管理 |
| POST | `/api/content/publish` | 对已有内容请求发布 | 管理 |
| GET | `/api/content` | 内容列表 | 管理 |
| GET | `/api/content/latest` | 最新内容 | 管理 |
| GET | `/api/research/daily` | 复盘报告列表 | 管理 |
| GET | `/api/research/daily/latest` | 最近报告 | 管理 |
| POST | `/api/research/pipeline` | 静态研究流水线 | 管理 |
| POST | `/api/dream/run` | 手动复盘指定时间窗口 | 管理 |
| GET | `/api/dream/insights` | 洞察列表 | 管理 |
| POST | `/api/dream/insights/{id}/approve` | 批准并消费动作 | 管理 |
| POST | `/api/dream/insights/{id}/reject` | 拒绝洞察 | 管理 |
| POST | `/api/dream/insights/{id}/retry-action` | 显式重试失败/历史未知动作 | 管理 |
| GET | `/api/memory/items` | 事实列表 | 管理 |
| GET | `/api/memory/items/{memoryId}/evidence` | 事实证据 | 管理 |
| PATCH | `/api/memory/items/{memoryId}/status` | 修改软状态 | 管理 |
| GET | `/api/memory/profiles` | 画像列表 | 管理 |
| GET | `/api/memory/recall-logs` | 召回审计 | 管理 |
| GET | `/api/memory/hypotheses` | 候选规则 | 管理 |
| PATCH | `/api/memory/hypotheses/{ruleId}/status` | 审核/生效重试 | 管理 |
| GET | `/api/memory/evolution-logs` | 进化日志 | 管理 |
| GET | `/api/memory/identities` | 身份映射列表 | 管理 |
| POST | `/api/memory/identities` | 新增或更新身份映射 | 管理 |
| PATCH | `/api/memory/identities/{identityId}/status` | 启用/停用映射 | 管理 |
| POST | `/api/rag/ingest` | 导入文本 | 管理 |
| GET | `/api/rag/search` | 检索知识库 | 管理 |
| POST | `/api/admin/ai-gateways/candidates` | 录入候选 | 管理 |
| GET | `/api/admin/ai-gateways/candidates` | 候选列表 | 管理 |
| POST | `/api/admin/ai-gateways/candidates/{id}/validate` | 真实连通验证 | 管理 |
| POST | `/api/admin/ai-gateways/candidates/{id}/promote` | 晋升生产池 | 管理 |
| GET | `/api/admin/ai-gateways` | 生产池列表 | 管理 |
| PATCH | `/api/admin/ai-gateways/{id}` | 更新启用/优先级等 | 管理 |
| DELETE | `/api/admin/ai-gateways/{id}` | 删除 endpoint | 管理 |
| POST | `/api/dev/local-mcp` | 本地验证 JSON-RPC 服务 | 仅本地开发开关注册，未接管理门禁 |

研究报告读取、任务审计和 MCP 读取已补齐鉴权，见 [G05](project-status.md#2-原审查编号处理)。
Actuator 来自依赖，实际暴露与健康配置应单独确认，不能把它计作已经完成依赖就绪检查。

### 2026-11 新增接口

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/assets` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/assets/{id}` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/assets/{id}/content` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/contacts/watches` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/drafts` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/drafts/{id}` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/experiences` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/health/live` | 公开探针，只返回状态 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/health/readiness` | 公开探针，只返回状态 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/knowledge/graph` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/operations/health` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/operations/retention-preview` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/plans/approvals` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/proactive/suggestions` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/risk-reviews` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/risk-reviews/{id}` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/task-pages` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| GET | `/api/tasks/{taskId}/plan` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/assets/synchronize` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/contacts/watches` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/drafts/{id}/decisions` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/drafts/{id}/notification-reconciliation` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/drafts/{id}/reconciliation` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/experiences/{id}/decisions` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/feishu/webhook` | 飞书签名/验证令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/goals` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/knowledge/graph/infer` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/knowledge/graph/refresh` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/knowledge/relations` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/knowledge/relations/{id}/decisions` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/plans/approvals/{id}/decisions` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/proactive/scan` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/proactive/suggestions/{id}/decisions` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/risk-reviews/{id}/decisions` | 管理令牌 | 2026-11 补全接口，见学习文档与对应 Controller |
| POST | `/api/telegram/webhook` | Telegram webhook secret | 2026-11 补全接口，见学习文档与对应 Controller |

### 常用请求体

| 接口 | 主要字段 |
| --- | --- |
| Execution tool-call | `toolName`、`arguments`（JSON 对象） |
| MCP call | `toolName`、`arguments`（JSON 字符串）、`taskId`、`agentName` |
| MCP approve / reject | `id` |
| MCP reconcile | `id`、`executionToken`、`resolution`、`resultContent`、`note` |
| Memory status / hypothesis status | `status` |
| Content produce | `topic` |
| RAG ingest | `content`、`sourceType`、`sourceId` |

MCP 核对 resolution 为 EXECUTED、FAILED、NOT_EXECUTED。
note 必填；成功时提供已核实结果；旧 token 不能覆盖新执行。
梦境 approve/retry-action 返回 `{insight, actionResult}`；前端使用 DreamApproveResult。
reviewStatus 与 actionStatus 独立；动作状态为 NOT_REQUESTED/PENDING/RUNNING/SUCCEEDED/FAILED/LEGACY_REVIEW。
重复审核返回原结果；相反终态返回 409。FAILED/LEGACY_REVIEW 只由显式重试开放，
不是重复调用 approve。当前尝试 token 不向 JSON 客户端暴露，失败说明和候选 ID 保留。

Execution、Content produce/publish、Research pipeline 可带 `Idempotency-Key` 请求头，
长度 1–128，允许字母、数字和 `:._-`。键绑定服务端操作域及规范 JSON 参数，
同键同参数返回原 taskId，同键不同参数返回 `409 / TASK_SUBMISSION_CONFLICT`，
非法键返回 `400 / INVALID_IDEMPOTENCY_KEY`；仍须管理认证。
接收成功仍为 HTTP 200；Execution 的 `status=ACCEPTED` 是接收标记，不是当前任务生命周期。
Redis 信号失败不会改变接收结果，数据库失败不返回接收成功。
键由 V21 持久化且目前无自动清理，重放即使在任务终态之后仍指向原任务。

## 3. 数据表与迁移

默认迁移目录：[db/migration](../src/main/resources/db/migration)。

已应用迁移的正文和注释均保持原样，避免改变 Flyway 校验值。V17 注释中的旧设计路径
现对应 [多步编排历史设计](archive/2026-10-25/multi-step-orchestration-design-2026-07-26.md)；
其他旧路径可按 [归档清单](archive/2026-10-25/README.md) 追溯，当前实现以本文和整体设计为准。

| 版本 | 主要内容 |
| --- | --- |
| V1 | `chat_message`、`procedural_memory`、`task_snapshot`、`task_state_transition` |
| V2 | `task_run`、`task_event` |
| V3 | `memory_item`、`memory_evidence`、`memory_profile` |
| V4 | `memory_recall_log`、`external_identity` |
| V5 | `draft_message` |
| V6 | 任务调度 payload、priority、retry、租约字段及可领取索引 |
| V7 | `research_report` |
| V8 | `tool_call_audit` |
| V9 | `dream_insight` |
| V10 | `pending_tool_call` |
| V11 | `content_piece` |
| V12 | `ai_gateway_candidate`、`ai_gateway_endpoint` |
| V13 | `task_checkpoint` |
| V14 | 内容视频/发布状态及关联字段 |
| V15 | 记忆访问字段、`hypothesis_rule`、`memory_evolution_log` |
| V16 | 规则激活时间和说明 |
| V17 | `task_plan`、`task_plan_step` 与唯一性/查询索引 |
| V18 | 内容审批、终态决策、发送中草稿的恢复索引 |
| V19 | 工具审批稳定键、执行 token/deadline、通知标志、`tool_approval_transition` |
| V20 | 梦境动作持久状态/token/期限/结果、待审唯一约束及存量去重与历史结果迁移 |
| V21 | `task_submission`：调用域/请求键唯一，规范载荷摘要、taskId；延迟外键与快照同事务提交 |

| V22 | ACTIVE 原文/作用域唯一、来源证据唯一；存量精确合并保留确认与原始审计，画像引用重写；仅临时表，无新增业务表 |

V6 是调度字段，V9 才是梦境表，不能沿用早期文件版本编号。
新增迁移：

| 版本 | 内容 |
| --- | --- |
| V23 | 业务操作键、风险复核、草稿通知与升级审计 |
| V24 | DAG 依赖、计划审核、经验 outbox、持久报告 |
| V25 | 会话主体、知识图谱、关注联系人与主动建议 |
| V26 | 消息通道轮询游标 |
| V27 | 真实媒体资产登记 |
| V28 | 步骤与经验的实测 token 用量 |
| V29 | 工具审批绑定计划节点，阻止结束计划的遗留外发 |
| V30 | 规划/步骤/工具执行尝试账本、完整预算和用量范围 |
| V31 | 经验语义版本、按目标与原路径去重、禁用旧改写模板自动复用 |
| V32 | 历史无时区预算尝试保守结算并标明统计不完整 |

默认共 40 张业务表；可选 RAG 增加 `rag_document`，不能把可选 SQL 放进默认 Flyway。

### 关键关系与不变量

| 关系 | 约束 / 解释 |
| --- | --- |
| taskId → task_snapshot | 任务事实；RUNNING 领取必须原子条件更新 |
| scope + request_key → task_submission → task_snapshot | 接收与 READY/审计同事务；同键同参数返回原任务，键目前保留无自动清理 |
| taskId → run / event / checkpoint | 运行尝试、事实流、业务断点分别保存；不互相替代 |
| taskId → task_plan → task_plan_step | 每任务一份计划，步骤顺序/键唯一；所有计划状态写入经 PlanStore |
| draftId → draft_message | 主人命令引用；PENDING 只有一次发送领取机会 |
| pendingId → 审批历史 | 每次执行有 token；终态通知可重投 |
| content_piece → pendingId | 视频和发布使用不同的审批关联；不共用一次批准 |
| memory_item → memory_evidence / memory_profile | 来源去重与事实/确定性画像共事务；合并保留原附件及审计，外部增强版本 CAS，真实 SQL 验收待 Docker |
| external_identity → subjectId | 同 owner、channel、externalId 映射到业务主体 |
| candidate → endpoint | 验证与晋升后参与生产调用，key 密文与指纹分离 |

业务引用不保证全部有外键。不要仅凭这张表推断数据库隔离、级联删除和一致性已经实现。

## 4. 配置归属

| 文件 / 类型 | 负责内容 |
| --- | --- |
| [application.yml](../src/main/resources/application.yml) | 端口/监听地址、profile、Flyway、配置导入 |
| [application-dev.yml](../src/main/resources/application-dev.yml) | 开发数据库、Redis |
| [application-prod.yml](../src/main/resources/application-prod.yml) | 生产监听地址；数据库/Redis需注入 |
| [config/persona.yml](../src/main/resources/config/persona.yml) | 主人、风格、通道、MCP、RAG、研究等环境变量接线 |
| [config/ai.yml](../src/main/resources/config/ai.yml) | Provider、中转池、摘要、加密主密钥 |
| [config/security.yml](../src/main/resources/config/security.yml) | 白名单、工具风险默认值及 overrides |
| [RuntimeProperties](../src/main/java/com/personaos/config/RuntimeProperties.java) | Worker/Dispatcher、心跳、租约缺省值 |
| [MemoryProperties](../src/main/java/com/personaos/config/MemoryProperties.java) | 记忆进化及其合并、遗忘、候选参数 |
| [RagProperties](../src/main/java/com/personaos/config/RagProperties.java) | RAG 与 embedding 缺省值 |
| [.env.example](../.env.example) | 环境变量示例；不是 Spring 自动加载器 |

## 5. 测试定位

| 改动 | 优先验证 |
| --- | --- |
| 租约 / 任务状态 | TaskSnapshotStoreTest、TaskWorkerTest、TaskDispatcherTest、PostgreSQL 集成测试 |
| 计划 | PlanStoreTest、PlanExecutorTest、并发计划/旧租约集成用例 |
| 审批 / MCP | DraftServiceTest、ToolApprovalServiceTest、ToolApprovalStoreTest、协议及 Controller 测试 |
| 内容续跑 | ContentPipelineServiceTest、ContentToolApprovalListenerTest、ContentApprovalReconcileJobTest |
| 程序经验 / 规则 | JsonStringTypeHandlerTest、RuleActivationServiceTest、HypothesisRuleServiceTest、JSONB 集成用例 |
| 前端主要操作 | `npm run build`、[浏览器验证脚本](../frontend/scripts/verify-operations.mjs) |

[RuntimeRecoveryPostgresIntegrationTest](../src/test/java/com/personaos/runtime/RuntimeRecoveryPostgresIntegrationTest.java)
在没有 Docker 时跳过；编译成功或 skipped 不能记为真实 SQL 已通过。
浏览器脚本使用模拟 API，无法证明外部工具和真实后端业务效果。
