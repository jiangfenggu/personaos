> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 文档目录与阅读顺序

维护日期：2026-10-25

## 使用方式

这份文件是 `docs/` 的索引。它帮助你按任务找到资料，不是每次开发的必读清单。

文档按用途分为以下类别：

- **系统概览**：帮助首次接手时建立最小心智模型。
- **当前专题**：做某个模块时看。
- **已合并归档**：早期分析、计划和交接材料，正文已收敛为跳转指针。
- **归档资料**：仍有参考价值但不应放在仓库根目录的历史研究材料。
- **规格底稿**：某次设计过程留下的 spec，适合查设计来源。
- **ADR**：重要架构决策记录，说明为什么当前选择某条技术路线。

不要从旧文档开始读。`personaos-technical-analysis.md`、
`personaos-technical-documentation.md`、`personaos-handoff-for-ai.md` 等早期文档
已经合并归档，现在只保留指向当前权威文档的说明。

## 阅读方式

首次接手时，先看 [PersonaOS 当前系统总览](#personaos-当前系统总览)，再按任务
选择一份模块地图或专题文档。修改代码时优先读目标文件、相关测试和对应专题；
不需要为了开始一个局部任务通读全部“当前”文档。

## PersonaOS 当前系统总览

PersonaOS 是以主人为中心的个人 Agent 操作系统。它不是聊天机器人，也不是工具箱。

当前代码已经形成这些主链路：

- **安全入口**：微信/HTTP 消息进入后先过 Prompt 注入、白名单、金融/外部写审批边界。
- **运行时内核**：任务入队、状态机、PostgreSQL 快照、run/event 审计、Dispatcher 恢复。
- **断点续跑决策**：当前不启用 LangGraph4j，断点续跑由 PersonaOS 自研运行时负责。
- **社交回复**：只在生成微信/社交回复时使用人格配置，其它决策保持客观中立。
- **草稿审批**：需要主人确认的回复或工具操作会挂起，等待主人批准/拒绝/编辑。
- **多 Agent**：Social、OwnerCommand、Research、Execution、Content 都走统一 Worker 结果模型。
- **内容 Agent**：脚本生成、视频工具审批、发布工具审批、审批结果回写。
- **研究 Agent**：每日复盘和只读 ResearchSource/RSS 来源。
- **MCP 工具层**：工具调用统一经过 `McpToolService -> ToolGuard -> ToolApprovalService`。
- **AI 路由**：DeepSeek、OpenAI、Claude、GLM、Gemini、Ollama、gateway pool fallback。
- **记忆/RAG**：长期记忆、记忆治理、记忆进化、可选 pgvector RAG 基座。

## 系统概览与按需参考

2026-10-14 修复说明：[安全入口、审批恢复与运行时修复](security-approval-runtime-repair-2026-10-14.md)。

2026-10-15 补全说明：[MCP 执行恢复、控制台操作入口与连测边界](mcp-console-readiness-2026-10-15.md)。
包含网关认证头、管理令牌默认拒绝、草稿发送核对、租约提交保护和内容审批自动续跑。

2026-10-25 复查说明：[程序记忆、规则来源校验与计划步骤租约修复](code-review-repair-2026-10-25.md)。
包含本轮回归结果和仍待真实 PostgreSQL、外部服务验证的边界。

下面的资料按用途排列。只有与当前任务相关的条目才是必需上下文。

| 用途 | 文档 | 何时阅读 |
|---|---|---|
| 系统实现和代码地图 | [personaos-environment-guide-zh.md](personaos-environment-guide-zh.md)、[personaos-code-map-zh.md](personaos-code-map-zh.md) | 首次接手或需要跨模块定位时 |
| 运行时和任务状态 | [task-state-machine-postgres.md](task-state-machine-postgres.md)、[runtime-audit-and-draft-compensation-2026-06-06.md](runtime-audit-and-draft-compensation-2026-06-06.md) | 修改队列、状态、恢复、审批审计时 |
| Agent、编排和 AI | [execution-agent-and-research-source-2026-07-05.md](execution-agent-and-research-source-2026-07-05.md)、[multi-step-orchestration-design-2026-07-26.md](multi-step-orchestration-design-2026-07-26.md) | 修改对应 Agent、编排或路由时 |
| 安全、记忆、MCP 和复盘 | 对应专题文档和最新审计 | 修改这些模块或排查相关问题时 |
| 本地运行 | [local-runtime-setup.md](local-runtime-setup.md) | 启动服务、运行集成测试或配置环境时 |

## 一天理解系统的阅读顺序

适合你想完整掌握 PersonaOS。

### 第一轮：建立全局地图

1. [execution-agent-and-research-source-2026-07-05.md](execution-agent-and-research-source-2026-07-05.md)
2. [local-capability-completion-2026-07-07.md](local-capability-completion-2026-07-07.md)
3. [runtime-mcp-profile-update-2026-07-07.md](runtime-mcp-profile-update-2026-07-07.md)
4. [code-audit-2026-07-05.md](code-audit-2026-07-05.md)
5. [personaos-code-map-zh.md](personaos-code-map-zh.md)

目标：知道现在代码里哪些模块是真的、哪些只是外部依赖还没联调。

### 第二轮：理解核心主链路

1. [task-state-machine-postgres.md](task-state-machine-postgres.md)
2. [runtime-audit-and-draft-compensation-2026-06-06.md](runtime-audit-and-draft-compensation-2026-06-06.md)
3. [message-channel-adapter-update-2026-06-06.md](message-channel-adapter-update-2026-06-06.md)

目标：理解任务如何入队、执行、挂起、恢复、审计，以及消息如何投递给主人。

### 第三轮：理解智能能力

1. [personaos-memory-system-design-2026-06-06.md](personaos-memory-system-design-2026-06-06.md)
2. [ai-gateway-pool-design-zh.md](ai-gateway-pool-design-zh.md)
3. [personaos-execution-plan-2026-06-14.md](personaos-execution-plan-2026-06-14.md)

目标：理解记忆、RAG、AI fallback、Research/Content/Execution Agent 的设计来源。

### 第四轮：查历史背景

1. [personaos-gap-analysis-2026-06-14.md](personaos-gap-analysis-2026-06-14.md)
2. [personaos-execution-plan-2026-06-14.md](personaos-execution-plan-2026-06-14.md)
3. [multi-agent-kanban-control.md](multi-agent-kanban-control.md)

目标：理解为什么代码按现在这个方向演进。

## 按模块阅读

### 1. 安全层与审批

先读：

1. [execution-agent-and-research-source-2026-07-05.md](execution-agent-and-research-source-2026-07-05.md)
2. [code-audit-2026-07-05.md](code-audit-2026-07-05.md)
3. [runtime-audit-and-draft-compensation-2026-06-06.md](runtime-audit-and-draft-compensation-2026-06-06.md)

重点代码：

- `security.SecurityFilter`
- `security.tool.ToolGuard`
- `mcp.McpToolService`
- `mcp.ToolApprovalService`
- `approval.service.DraftService`

### 2. 运行时、断点续跑、任务状态机

先读：

1. [task-state-machine-postgres.md](task-state-machine-postgres.md)
2. [runtime-audit-and-draft-compensation-2026-06-06.md](runtime-audit-and-draft-compensation-2026-06-06.md)
3. [execution-agent-and-research-source-2026-07-05.md](execution-agent-and-research-source-2026-07-05.md)

重点代码：

- `runtime.TaskQueue`
- `runtime.TaskWorker`
- `runtime.TaskDispatcher`
- `runtime.TaskSnapshotStore`
- `runtime.TaskCheckpointStore`
- `runtime.controller.TaskQueryController`

### 3. 社交回复和人格隔离

先读：

1. [personaos-code-map-zh.md](personaos-code-map-zh.md)
2. [message-channel-adapter-update-2026-06-06.md](message-channel-adapter-update-2026-06-06.md)
3. [personaos-reading-guide-and-code-reference-zh.md](personaos-reading-guide-and-code-reference-zh.md)

重点代码：

- `social.SocialMessageHandler`
- `social.SocialReplyPipeline`
- `persona.PersonaService`
- `cognition.CognitionEngine`
- `cognition.ValueScoringService`

原则：人格只用于社交回复格式化，不参与系统底层决策。

### 4. 内容 Agent

先读：

1. [execution-agent-and-research-source-2026-07-05.md](execution-agent-and-research-source-2026-07-05.md)
2. [code-audit-2026-07-05.md](code-audit-2026-07-05.md)

重点代码：

- `agent.ContentAgentWorker`
- `content.ContentPipelineService`
- `content.ContentToolApprovalListener`
- `content.ContentController`
- `content.ContentPiece`

当前边界：

- 脚本生成可以直接落库。
- 视频生成、发布必须走 MCP 工具审批。
- 审批结果会回写内容状态，但真实视频/发布工具仍需要实际 MCP server 联调。

### 5. 研究 Agent

先读：

1. [execution-agent-and-research-source-2026-07-05.md](execution-agent-and-research-source-2026-07-05.md)
2. [personaos-execution-plan-2026-06-14.md](personaos-execution-plan-2026-06-14.md)

重点代码：

- `agent.ResearchAgentWorker`
- `research.DailyReviewService`
- `research.ResearchSource`
- `research.RssResearchSource`
- `research.DailyResearchJob`

当前边界：研究来源只读，可失败可跳过，不允许外部写。

### 6. 执行 Agent 与 MCP

先读：

1. [execution-agent-and-research-source-2026-07-05.md](execution-agent-and-research-source-2026-07-05.md)
2. [code-audit-2026-07-05.md](code-audit-2026-07-05.md)

重点代码：

- `agent.ExecutionAgentWorker`
- `mcp.McpToolService`
- `mcp.McpToolRegistry`
- `mcp.HttpJsonRpcMcpTransport`
- `mcp.ToolApprovalService`

原则：ExecutionAgentWorker 不直接执行外部动作，只把工具调用交给 MCP 安全链。

### 7. AI 路由和中转池

先读：

1. [execution-agent-and-research-source-2026-07-05.md](execution-agent-and-research-source-2026-07-05.md)
2. [ai-gateway-pool-design-zh.md](ai-gateway-pool-design-zh.md)

重点代码：

- `ai.AiRouterService`
- `ai.AiProvider`
- `ai.OpenAiProvider`
- `ai.GeminiProvider`
- `ai.GlmProvider`
- `ai.gateway.*`

当前路由顺序：

```text
deepseek -> openai -> claude -> glm -> gemini -> ollama -> gateway_pool
```

### 8. 长期记忆、画像、RAG

先读：

1. [personaos-memory-system-design-2026-06-06.md](personaos-memory-system-design-2026-06-06.md)
2. [personaos-code-map-zh.md](personaos-code-map-zh.md)
3. [personaos-execution-plan-2026-06-14.md](personaos-execution-plan-2026-06-14.md)

重点代码：

- `memory.longterm.*`
- `memory.ProceduralMemoryService`
- `rag.RagService`
- `rag.EmbeddingService`

注意：pgvector RAG 是可选基座，需要手动启用数据库扩展和 DDL。

## 全部文档索引

| 文档 | 分类 | 当前用途 | 建议 |
|---|---|---|---|
| [README.md](README.md) | 当前入口 | 文档地图、阅读顺序、模块索引。 | 按需查阅 |
| [execution-agent-and-research-source-2026-07-05.md](execution-agent-and-research-source-2026-07-05.md) | 当前参考 | 7 月最新实现说明。 | 按需阅读 |
| [local-capability-completion-2026-07-07.md](local-capability-completion-2026-07-07.md) | 当前参考 | 本机能力补全：真实 MCP、真实 embedding、前端错误透传、恢复集成测试。 | 按需阅读 |
| [runtime-mcp-profile-update-2026-07-07.md](runtime-mcp-profile-update-2026-07-07.md) | 当前参考 | 运行时心跳、本地内容 MCP、主人画像和对方画像设计边界。 | 按需阅读 |
| [code-audit-2026-07-05.md](code-audit-2026-07-05.md) | 当前参考 | 最新代码审计和过度设计收敛。 | 按需阅读 |
| [personaos-code-map-zh.md](personaos-code-map-zh.md) | 当前参考 | 代码包和模块地图。 | 按需阅读 |
| [personaos-reading-guide-and-code-reference-zh.md](personaos-reading-guide-and-code-reference-zh.md) | 当前参考 | 详细类、表、接口索引。 | 查表 |
| [local-runtime-setup.md](local-runtime-setup.md) | 当前参考 | 本地运行、测试、配置。 | 启动前读 |
| [ai-gateway-pool-design-zh.md](ai-gateway-pool-design-zh.md) | 当前专题 | AI 中转池设计。 | 改 AI 路由时读 |
| [personaos-memory-system-design-2026-06-06.md](personaos-memory-system-design-2026-06-06.md) | 当前专题 | 记忆系统设计。 | 改记忆/RAG 时读 |
| [task-state-machine-postgres.md](task-state-machine-postgres.md) | 当前专题 | 任务状态机和 PostgreSQL 快照。 | 改运行时时读 |
| [runtime-audit-and-draft-compensation-2026-06-06.md](runtime-audit-and-draft-compensation-2026-06-06.md) | 当前专题 | run/event 审计、草稿补偿。 | 改审批/审计时读 |
| [message-channel-adapter-update-2026-06-06.md](message-channel-adapter-update-2026-06-06.md) | 当前专题 | 多通道消息抽象。 | 改微信/Telegram/飞书时读 |
| [personaos-execution-plan-2026-06-14.md](personaos-execution-plan-2026-06-14.md) | 当前专题 | 6 月中旬执行计划和 P1/P2 路线。 | 看路线 |
| [personaos-gap-analysis-2026-06-14.md](personaos-gap-analysis-2026-06-14.md) | 当前专题 | 6 月中旬差距分析。 | 判断缺口 |
| [personaos-development-plan-2026-06-04.md](personaos-development-plan-2026-06-04.md) | 已合并归档 | 早期阶段计划，已改为跳转指针。 | 不用通读 |
| [personaos-architecture.md](personaos-architecture.md) | 已合并归档 | 早期整体架构图，已改为跳转指针。 | 看代码地图 |
| [implementation-update-2026-06-06.md](implementation-update-2026-06-06.md) | 已合并归档 | 6 月 6 日实现进度，已被 7 月实现说明覆盖。 | 不用通读 |
| [code-change-review-2026-06-06.md](code-change-review-2026-06-06.md) | 已合并归档 | 6 月代码审查，已被 7 月审计覆盖。 | 看最新审计 |
| [personaos-code-completion-plan-2026-06-07.md](personaos-code-completion-plan-2026-06-07.md) | 已合并归档 | 6 月 7 日补全计划，已改为跳转指针。 | 不用通读 |
| [personaos-next-week-plan-2026-06-01.md](personaos-next-week-plan-2026-06-01.md) | 已合并归档 | 早期下周计划，已改为跳转指针。 | 不作为当前状态 |
| [personaos-handoff-for-ai.md](personaos-handoff-for-ai.md) | 已合并归档 | 早期 AI 接手文档，已改为跳转指针。 | 看 TXT/README |
| [personaos-jira-tasks.md](personaos-jira-tasks.md) | 已合并归档 | 早期任务清单，已改为跳转指针。 | 看最新计划/审计 |
| [personaos-technical-documentation.md](personaos-technical-documentation.md) | 已合并归档 | 早期技术文档，已改为跳转指针。 | 看代码参考 |
| [personaos-technical-analysis.md](personaos-technical-analysis.md) | 已合并归档 | 早期全量扫描，已改为跳转指针。 | 看最新审计 |
| [multi-agent-kanban-control.md](multi-agent-kanban-control.md) | 专题/规划 | 多 Agent 看板控制设计。 | 做控制台/多 Agent 时读 |
| [document-reading-guide-zh.md](document-reading-guide-zh.md) | 兼容入口 | 旧阅读指南，现在指向本文件。 | 不再维护详细内容 |
| [adr/2026-07-05-runtime-langgraph4j-decision.md](../../adr/2026-07-05-runtime-langgraph4j-decision.md) | ADR | 记录当前暂不接入 LangGraph4j、保留自研运行时的决策。 | 改运行时前先读 |
| [archive/ai-integration-research-2026-06-07/README.md](../ai-integration-research-2026-06-07/README.md) | 归档资料 | 6 月 7 日 AI 集成研究资料，已从仓库根目录移入归档区。 | 查历史研究时读 |
| [superpowers/specs/2026-06-06-message-channel-design.md](../../superpowers/specs/2026-06-06-message-channel-design.md) | 规格底稿 | 消息通道设计 spec。 | 查设计来源 |
| [superpowers/specs/2026-06-08-context-compression-design.md](../../superpowers/specs/2026-06-08-context-compression-design.md) | 规格底稿 | 上下文压缩设计 spec。 | 改 context 时读 |

## 已合并归档的旧文档

这批文档已经不保留旧正文，只保留“合并到哪里”的说明：

- `personaos-technical-analysis.md`
- `personaos-technical-documentation.md`
- `personaos-handoff-for-ai.md`
- `personaos-jira-tasks.md`
- `personaos-next-week-plan-2026-06-01.md`
- `personaos-development-plan-2026-06-04.md`
- `personaos-code-completion-plan-2026-06-07.md`
- `implementation-update-2026-06-06.md`
- `code-change-review-2026-06-06.md`
- `personaos-architecture.md`

旧正文如需追溯，请通过 git 历史查看。

## 当前不要误读的地方

- 已合并归档文档只用于跳转，不代表当前系统状态。
- RAG 文档里的 pgvector 能力是可选能力，不是默认启动能力。
- 内容 Agent 已有审批闭环，但真实视频/发布仍需要实际 MCP server。
- LangGraph4j 依赖已在 `pom.xml` 中注释，当前运行时不要按 LangGraph4j 实现理解。

## 建议以后怎么维护文档

新增文档时按这个规则：

- 最新实现说明：用日期文件，例如 `feature-name-YYYY-MM-DD.md`。
- 当前入口：只更新本 `README.md`。
- 历史文档不直接删除；如果重复或过期，改成“已合并归档”指针。
- 如果某份旧文档状态过期，不继续维护正文，只在文件头和 `README.md` 里标注归档去向。
- 只更新受影响的事实、命令、决策或导航链接。
- 只有新增重要决策、独立实施记录或文档分类变化时，才新增或调整对应文档。
- 历史计划和审计保留其历史语境，不因每次改动重新整理成当前指令。
