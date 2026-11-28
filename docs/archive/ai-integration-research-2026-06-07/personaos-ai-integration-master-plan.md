# PersonaOS 四类 AI 能力集成总体方案

日期：2026-06-07
范围：多 Agent 工作流自动化、本地优先 AI 助手、Agentic RAG 知识库、个人/团队 MCP 助手。
基线：`C:\projects\personaos` 当前 Java/Spring Boot 项目、现有 docs、已克隆开源项目。

## 第 1 页：总判断

PersonaOS 当前不是空白项目。它已经有 Spring Boot 主服务、Redis 队列、PostgreSQL 状态快照、任务运行记录、任务事件审计、消息通道抽象、长期记忆雏形、`AgentWorker` 接口和 `SocialAgentWorker` 实现。这个基线决定了集成策略不能是“引入一个大框架替换现有系统”，而应该是“保留 Java 主控内核，把外部项目拆成协议、服务、库、参考实现四类来吸收”。

四类能力的主次关系也需要明确。多 Agent 工作流是调度骨架，本地优先 AI 是模型路由能力，Agentic RAG 是知识检索能力，MCP 是工具生态能力。它们不应该四条线并行硬做，而应该围绕 `TaskDispatcher -> AgentWorker -> AiRouterService -> Memory/RAG/MCP -> TaskEvent` 形成统一执行链。

推荐目标：PersonaOS 成为一个本地优先、可审计、可扩展的个人认知操作系统。它既能处理微信/Telegram/飞书消息，也能运行研究、写作、执行、知识库、工具调用等 agent lane，并且所有高风险动作都经过审批、审计和权限策略。

## 第 2 页：当前项目基线

当前项目的核心优势是边界已经开始形成。`TaskWorker` 不再只是业务处理器，已经开始委托 `AgentWorker`；`TaskRunStore` 和 `TaskEventStore` 已经让执行过程有审计基础；`MessageChannel` 已经把平台发送逻辑抽出；`LongTermMemoryService` 已经从大服务拆出提取、主体解析、画像投影等子模块。

这说明下一步最应该补的是“调度层”和“能力层”，而不是继续在 `TaskWorker` 内部加分支。现有 docs 里已经多次指出 `TaskDispatcher`、Agent lane、MCP skill registry、pgvector、记忆召回日志是后续方向。新的集成方案应当延续这些结论。

当前风险是：工作区存在大量未提交变更，很多文档和代码都还在演进状态。集成计划必须先以文档和设计为准，后续实施时要先收口当前变更、跑通测试，再做新能力开发。

## 第 3 页：四类能力的正确边界

多 Agent 工作流负责“谁来做、什么时候做、做完如何推进状态”。它不直接决定模型、不直接持久化知识、不直接调用外部工具。它的核心对象应该是 task、run、event、lane、lease、dependency、resource lock。

本地优先 AI 助手负责“模型在哪里运行、如何选择模型、什么时候降级”。它应该落在 `AiRouterService` 和 provider 抽象上，不应该侵入每个 agent。业务 agent 只表达需求：隐私等级、推理质量、延迟预算、成本预算、上下文长度。

Agentic RAG 负责“从外部知识中找证据、组织上下文、注入 prompt”。它和长期记忆不是一回事。长期记忆管理用户、联系人、任务事实；RAG 管文档、网页、项目资料、团队知识库。

MCP 助手负责“工具协议和工具生态”。它不是任意代码执行器，也不是绕过审批的后门。PersonaOS 应该同时实现 MCP client 和 MCP server，但所有工具调用必须经过权限、审批、审计。

## 第 4 页：推荐总体架构

目标结构为：入口层接收消息和命令，任务进入 PostgreSQL；Redis 只做唤醒信号；`TaskDispatcher` 原子 claim 任务；按 `AgentLane` 找到合适的 `AgentWorker`；agent 通过 `AiRouterService` 使用本地或云端模型；需要知识时调用 RAG，需要个人事实时调用 Memory，需要外部动作时调用 MCP；所有过程写 `TaskRun` 和 `TaskEvent`。

这个架构把四类能力放到同一条控制链里，避免出现四套互相绕开的系统。它也符合 PersonaOS 已有的设计文档：Redis 不做事实源，PostgreSQL 做运行事实源，worker 不直接绑定平台，agent lane 逐步拆分。

第一版不建议引入独立微服务过多。除 Ollama/LocalAI/Qdrant 这类天然外部服务外，其余控制逻辑优先留在 Java 主服务内。这样能保留当前测试、配置和审计链路。

## 第 5 页：多 Agent 工作流目标

多 Agent 的最小目标不是让多个 LLM 互相聊天，而是让任务可拆分、可并发、可暂停、可恢复、可审计。PersonaOS 的 agent lane 应按业务责任划分，而不是按模型划分。

建议第一批 lane：

| Lane | 职责 | 风险等级 |
|---|---|---|
| `SocialAgentWorker` | 社交消息理解、草稿、回复 | 中 |
| `ResearchAgentWorker` | 资料检索、知识库查询、网页/文件阅读 | 低到中 |
| `ContentAgentWorker` | 写作、总结、方案、文档草稿 | 中 |
| `RagAgentWorker` | 面向知识库的查询、证据组织 | 低 |
| `McpToolAgentWorker` | 工具发现、工具调用编排 | 中到高 |
| `ExecutionAgentWorker` | 执行外部动作，如发消息、写文件、改状态 | 高 |

其中 `ExecutionAgentWorker` 必须最晚做，因为它最容易绕过安全边界。前期应让 Research、Content、RAG 先跑起来。

## 第 6 页：TaskDispatcher 设计

`TaskDispatcher` 是多 Agent 的核心。它不执行业务，只负责从 PostgreSQL 中找出可执行任务，并做原子 claim。现有 `TaskWorker` 固定线程池和 Redis pop 机制可以先保留，但最终应该让 Redis 从“任务事实源”降级为“唤醒信号”。

建议新增字段：`assignee_agent`、`priority`、`scheduled_at`、`claimed_by`、`lease_expires_at`、`current_run_id`、`last_heartbeat_at`、`dependency_state`、`resource_key`。这些字段支持优先级、延迟任务、租约过期回收、资源锁和依赖推进。

第一阶段实现可以很小：`TaskDispatcher` 定时扫描 `READY` 任务，按优先级排序，使用 SQL 条件更新 claim，成功后把任务交给现有 `TaskWorker.processTask` 或新的 `AgentExecutor`。这能把改动面控制在 runtime 包。

## 第 7 页：AgentWorker 扩展规范

现有 `AgentWorker` 接口应继续保留，但需要扩展元数据。仅有 `supports(context)` 和 `run(context)` 不足以支持调度、观测和权限。

建议新增 `AgentDescriptor`：

| 字段 | 用途 |
|---|---|
| `agentName` | 审计、run 记录、控制台显示 |
| `lane` | social/research/content/rag/mcp/execution |
| `supportedTaskTypes` | 任务类型匹配 |
| `maxConcurrency` | lane 并发 |
| `resourceLockPolicy` | 是否需要联系人、文档、账号等资源锁 |
| `riskLevel` | 默认动作风险 |
| `requiresApprovalByDefault` | 是否默认审批 |

这样 `TaskDispatcher` 可以基于描述符做调度，而不是散落 `if` 分支。

## 第 8 页：LangGraph4j 的位置

PersonaOS 的 `pom.xml` 已经引入 LangGraph4j core 和 postgres saver。它应该用于“复杂任务内的步骤图”，而不是替换 `TaskDispatcher`。

推荐用法：`TaskDispatcher` 负责任务领取和 lane 选择；某个 agent 内部如果需要多步骤推理，就使用 LangGraph4j。比如 Research Agent 内部可以是 `plan -> retrieve -> verify -> synthesize -> cite`；Content Agent 内部可以是 `outline -> draft -> critique -> revise -> approval`。

LangGraph4j 的 checkpoint 能和 PostgreSQL 配合，但要避免和 PersonaOS 自己的 `task_run` 重复。建议把 LangGraph checkpoint 当作 agent 内部状态，把 `task_run/task_event` 当作系统级审计状态。

## 第 9 页：CrewAI、AutoGen、OpenAI Agents SDK 的位置

这些项目适合作为参考或 sidecar，不适合直接嵌入 PersonaOS Java 主进程。

CrewAI 的价值在于 crews、flows、YAML agent/task 配置。PersonaOS 可以借鉴它的“角色 + 任务 + 工具 + 流程”配置方式，设计自己的 `agent_definition` 和 `task_template`。

AutoGen 的价值在于多 agent 对话、MCP 示例和 Studio 形态，但其 README 已标识 maintenance mode，并引导到新的 Microsoft Agent Framework。PersonaOS 不应以 AutoGen 作为主依赖。

OpenAI Agents SDK 的价值在于 handoffs、guardrails、tracing 的概念。PersonaOS 可以借鉴这些概念建立 `handoff_event`、`guardrail_result`、`trace_id`，但不需要把 Python SDK 引入主服务。

## 第 10 页：本地优先 AI 目标

本地优先不是“只用本地模型”。正确目标是：隐私数据优先本地处理，可离线降级，低成本任务走本地，高质量任务可路由到云端。

PersonaOS 当前有 `ClaudeService`、`DeepSeekService` 和 `AiRouterService`，说明模型路由已经有雏形。下一步要把 provider 抽象明确化：

| Provider | 角色 |
|---|---|
| `ClaudeProvider` | 高质量写作、复杂推理 |
| `DeepSeekProvider` | 成本友好的云端推理 |
| `OllamaProvider` | 本地隐私任务、轻量总结 |
| `LocalAiProvider` | OpenAI-compatible 本地服务 |
| `LlamaCppProvider` | 轻量本地 server 备选 |

agent 不直接调用具体服务，只向 router 提交 `AiRequest`。

## 第 11 页：Ollama 集成

Ollama 是第一优先本地服务。它安装和启动简单，支持 REST API，也有大量社区集成。PersonaOS 应先接 Ollama，而不是先接 vLLM。

建议新增配置：

```yaml
persona:
  ai:
    providers:
      ollama:
        enabled: true
        base-url: http://localhost:11434
        chat-model: qwen2.5:7b
        embedding-model: nomic-embed-text
        timeout-ms: 60000
```

第一版支持 chat 和 embedding 即可。chat 给 Social/Content/Research 低风险任务使用，embedding 给 RAG 摄取和召回使用。

## 第 12 页：LocalAI 和 llama.cpp 的位置

LocalAI 提供 OpenAI-compatible API，适合作为统一本地模型后端。它比 Ollama 更偏服务化和后端可配置，适合后续需要多个模型、多个 backend、Docker 部署时引入。

llama.cpp 更底层，适合作为性能、量化、server 的参考。PersonaOS 不建议直接绑定 llama.cpp 的内部能力，而是通过其 OpenAI-compatible server 或 LocalAI 间接使用。

推荐顺序：第一阶段 Ollama；第二阶段 LocalAI；第三阶段才考虑 llama.cpp server 的专项优化。

## 第 13 页：vLLM 的位置

vLLM 是高吞吐推理服务。它适合多人、多任务、大模型服务，不适合作为个人本地 MVP 的第一依赖。PersonaOS 当前更需要稳定的本地模型入口，而不是 GPU 服务集群。

vLLM 应进入“生产参考”目录：当 PersonaOS 未来有团队部署、共享 GPU、并发 agent 批量推理需求时，再把 vLLM 作为 OpenAI-compatible endpoint 接入 `AiRouterService`。

需要提前设计的是路由字段：`latencyBudget`、`qualityTier`、`privacyLevel`、`maxContextTokens`、`costBudget`。这些字段未来可以同时适配 Ollama、LocalAI、vLLM 和云模型。

## 第 14 页：Open WebUI 的位置

Open WebUI 不应该成为 PersonaOS 的核心 UI。它的价值是参考本地模型管理、用户体验、离线模式和 Ollama 集成方式。

PersonaOS 后续控制台可以借鉴它的功能集合：模型列表、会话历史、知识库管理、工具开关、用户设置。但 PersonaOS 的核心控制台还要显示 task、run、event、memory、MCP tool call，这是 Open WebUI 不覆盖的。

因此 Open WebUI 适合做“本地模型管理参考”和“临时调试 UI”，不适合直接嵌入。

## 第 15 页：Agentic RAG 目标

PersonaOS 的 RAG 不能只做 top-k 向量搜索。当前记忆设计文档已经强调召回质量、可追溯、隔离、审计。Agentic RAG 应该是“摄取、解析、分块、向量化、关键词召回、重排、证据引用、注入预算、召回日志”的完整链路。

第一版目标：

1. 支持本地 markdown/txt/pdf/docx 的摄取。
2. 使用 PostgreSQL + pgvector 存 chunk 和 embedding。
3. 支持 metadata 过滤：owner、workspace、source、permission、document type。
4. 查询时做 hybrid search。
5. 返回答案时附 evidence chunk。
6. 写入 `rag_recall_log`，便于调试召回失败。

## 第 16 页：RAG 与长期记忆边界

长期记忆和 RAG 必须分开。长期记忆存事实，例如“张三是某项目负责人”“主人偏好中文简明报告”“某联系人讨厌长消息”。RAG 存资料，例如项目文档、会议纪要、代码说明、外部网页。

两者都可以参与 prompt，但召回策略不同。长期记忆强调主体、置信度、证据和治理状态；RAG 强调文档来源、chunk、相似度、关键词匹配和引用。

推荐内部接口：

| 接口 | 职责 |
|---|---|
| `MemoryRetriever` | 召回用户/联系人/任务事实 |
| `KnowledgeRetriever` | 召回文档知识 |
| `ContextAssembler` | 合并当前上下文、记忆、知识、工具结果 |
| `RecallAuditStore` | 记录召回与注入过程 |

## 第 17 页：pgvector 第一优先

pgvector 是 PersonaOS 第一版 RAG 的最优选择，因为项目已经依赖 PostgreSQL，docker-compose 已有 PostgreSQL 服务，Flyway 已经在使用。

第一版数据表建议：

| 表 | 说明 |
|---|---|
| `knowledge_source` | 文档源、路径、owner、workspace |
| `knowledge_document` | 解析后的文档记录 |
| `knowledge_chunk` | chunk 文本、metadata、embedding |
| `knowledge_ingest_job` | 摄取任务状态 |
| `rag_recall_log` | 查询、候选、注入、答案引用 |

pgvector 的 HNSW、IVFFlat、hybrid search 能覆盖第一阶段需求。Qdrant 可作为第二阶段独立向量库选项。

## 第 18 页：Qdrant 的位置

Qdrant 适合大规模向量检索、payload filter、稠密/稀疏/多向量搜索。它的服务化形态比 pgvector 更强，但也引入额外部署和备份复杂度。

PersonaOS 不应第一阶段引入 Qdrant，除非 pgvector 的性能或功能明显不够。更稳妥的方式是先定义 `EmbeddingStore` 接口，第一实现是 pgvector，第二实现才是 Qdrant。

这样未来迁移不会影响 `KnowledgeRetriever`、`RagAgentWorker` 和 prompt 组装。

## 第 19 页：LlamaIndex 与 RAGFlow 的位置

LlamaIndex 的价值在于文档摄取、索引、retriever、agentic query pattern。它是 Python 生态，适合参考和 sidecar，不适合直接嵌进 Java 主进程。

RAGFlow 的价值在于复杂文档解析、模板化 chunk、grounded citation 和完整 RAG 应用架构。它适合做“RAG 产品形态参考”，尤其是文档解析、引用、数据源管理、工作流 UI。

PersonaOS 可以借鉴它们的策略，但第一版实现应在 Java 内完成最小链路：文件读取、chunk、embedding、pgvector、检索、引用。

## 第 20 页：LangChain4j 的位置

LangChain4j 对 PersonaOS 很重要，因为它是 JVM 生态，覆盖模型、embedding、document loader、document parser、embedding store、RAG、tools、MCP、Spring Boot 集成等模块。

但当前 PersonaOS 已经有自己的 `AiRouterService`、memory 和 runtime，不应直接把所有 LangChain4j 抽象铺满。推荐只选几个点：

1. 文档 loader/parser。
2. Ollama embedding/chat model。
3. pgvector 或 qdrant embedding store。
4. RAG content retriever。
5. MCP client/server 参考。

原则：用 LangChain4j 补能力，不用它替换 PersonaOS 的领域边界。

## 第 21 页：MCP 目标

MCP 是 PersonaOS 动态技能扩展的核心协议。它让模型通过统一协议发现 tools、resources、prompts，并调用外部系统。

PersonaOS 应该有两个方向：

1. 作为 MCP server：把 PersonaOS 的任务、记忆、知识库、草稿审批、消息发送暴露给外部 AI 客户端。
2. 作为 MCP client：连接文件、GitHub、数据库、浏览器、团队系统等外部 MCP server。

这两个方向都必须接入 PersonaOS 的安全策略。尤其是 client 方向，不能让 agent 直接调用任意外部工具。

## 第 22 页：MCP Java SDK 集成

MCP Java SDK 是主集成选项。它有 Java/Spring 生态适配潜力，和 PersonaOS 技术栈匹配。

建议新增包：

```text
com.personaos.mcp
  McpClientRegistry
  McpServerRegistry
  McpToolDescriptor
  McpToolCallRequest
  McpToolCallResult
  McpToolRiskPolicy
  McpToolAuditStore
```

第一版只做工具发现和只读工具调用。高风险工具先进入草稿审批，不直接执行。

## 第 23 页：MCP Servers 参考

`modelcontextprotocol/servers` 提供参考 server。它适合帮助 PersonaOS 理解 MCP server 的目录结构、工具定义方式、客户端使用方式。

不要把所有 reference server 都作为 PersonaOS 依赖。应按需要接入：filesystem、git、github、postgres、browser、fetch 等。每接一个 server，都要定义风险等级和允许的 workspace 范围。

建议先接只读工具：文件读取、知识库查询、任务查询。写操作例如写文件、发消息、改数据库必须后置。

## 第 24 页：安全和审批模型

四类能力全部依赖统一安全模型。没有安全模型，多 Agent、RAG 和 MCP 都会互相放大风险。

建议定义动作风险等级：

| 等级 | 示例 | 策略 |
|---|---|---|
| L0 | 读取公开配置、模型列表 | 允许 |
| L1 | 读取个人知识库、任务状态 | 记录审计 |
| L2 | 生成草稿、读取敏感资料 | 需要权限和可解释记录 |
| L3 | 发消息、写文件、调用外部 API | 必须审批 |
| L4 | 删除数据、执行 shell、转账 | 默认禁止或强审批 |

`McpToolAgentWorker` 和 `ExecutionAgentWorker` 必须先调用 risk policy，再决定是否执行。

## 第 25 页：数据模型总览

建议新增或扩展的数据域：

1. Runtime：`task_snapshot` 扩展 claim/lease/dependency 字段。
2. Agent：`agent_definition`、`agent_lane_config`。
3. RAG：`knowledge_source`、`knowledge_document`、`knowledge_chunk`、`rag_recall_log`。
4. MCP：`mcp_server`、`mcp_tool`、`mcp_tool_call_log`。
5. AI Router：`ai_model_provider`、`ai_request_log`、`ai_cost_record`。
6. Security：`tool_risk_policy`、`approval_request`。

第一阶段不一定全部建表，但文档和接口要按这些边界设计，避免后面迁移困难。

## 第 26 页：API 计划

控制台 API 应该先服务调试，不急着做 UI。

建议新增：

| API | 用途 |
|---|---|
| `GET /api/tasks/{taskId}/runs` | 查看任务运行 |
| `GET /api/tasks/{taskId}/events` | 查看任务事件 |
| `GET /api/agents` | 查看 agent lane |
| `POST /api/knowledge/sources` | 创建知识源 |
| `POST /api/knowledge/ingest` | 触发摄取 |
| `POST /api/knowledge/query` | 检索知识库 |
| `GET /api/mcp/servers` | MCP server 列表 |
| `POST /api/mcp/tools/call` | 受控工具调用 |
| `GET /api/ai/providers` | 模型 provider 状态 |

这些 API 都应返回 trace id，方便串联日志。

## 第 27 页：配置计划

配置应分为模型、RAG、MCP、Agent、Runtime 五块。

```yaml
persona:
  runtime:
    dispatcher:
      enabled: true
      poll-interval-ms: 1000
      lease-seconds: 60
  agents:
    social:
      max-concurrency: 2
    research:
      max-concurrency: 2
  rag:
    embedding-provider: ollama
    store: pgvector
  mcp:
    client:
      enabled: true
  ai:
    routing:
      privacy-first: true
```

配置要尽量和 Spring Boot `@ConfigurationProperties` 对齐，方便测试和环境覆盖。

## 第 28 页：实施阶段一

阶段一目标：稳定现有运行时，为四类能力准备统一骨架。

交付：

1. 收口当前工作区变更。
2. 确认测试基线。
3. `TaskWorker` 线程数配置化。
4. `TaskEvent.kind` 常量化。
5. `AgentWorker` 增加 descriptor。
6. 控制台查询 API 补齐 task/run/event。

这一阶段不接真实 MCP，不做完整 RAG，不跑复杂 graph。目标是降低后续集成风险。

## 第 29 页：实施阶段二

阶段二目标：接入本地优先 AI。

交付：

1. 新增 `AiProvider` 接口。
2. 改造 `ClaudeService`、`DeepSeekService` 为 provider。
3. 新增 `OllamaProvider`。
4. `AiRouterService` 支持本地/云端路由。
5. 记录 `ai_request_log`。
6. 添加模型健康检查 API。

验收：断网或不配置云端 key 时，低风险任务可通过 Ollama 完成。

## 第 30 页：实施阶段三

阶段三目标：Agentic RAG 第一版。

交付：

1. PostgreSQL 安装 pgvector。
2. Flyway 新增知识库表。
3. 新增文档摄取服务。
4. 新增 embedding provider。
5. 新增 hybrid retriever。
6. 新增 `RagAgentWorker`。
7. 召回结果写 `rag_recall_log`。

验收：导入 PersonaOS docs 后，Research/RAG agent 能带引用回答项目架构问题。

## 第 31 页：实施阶段四

阶段四目标：MCP 助手第一版。

交付：

1. 引入 MCP Java SDK。
2. 新增 `McpClientRegistry`。
3. 新增 `McpToolRegistry`。
4. 接一个只读 MCP server。
5. 工具调用写 `mcp_tool_call_log`。
6. L2/L3 工具调用进入审批。
7. PersonaOS 暴露一个只读 MCP server：任务查询、知识库查询。

验收：外部 MCP client 可以查询 PersonaOS 任务和知识库；PersonaOS agent 可以通过 MCP 调用只读外部工具。

## 第 32 页：实施阶段五与最终路线

阶段五目标：多 Agent workflow 正式化。

交付：

1. `TaskDispatcher` 原子 claim。
2. 租约过期回收。
3. Agent lane 并发池。
4. resource lock。
5. dependency table。
6. LangGraph4j 接入 Research/Content 复杂流程。
7. 控制台显示 task graph、runs、events、tool calls、recall logs。

最终推荐路线：

```text
稳定当前运行时
-> 本地模型 provider
-> pgvector RAG
-> 只读 MCP
-> TaskDispatcher
-> 多 Agent lane
-> 高风险工具审批
-> 控制台可观测
```

这个顺序能最大程度复用 PersonaOS 当前代码，同时避免把多个外部框架一次性引入主链路。
