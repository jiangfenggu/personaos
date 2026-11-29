# PersonaOS 整体设计

核对日期：2026-11-05。本文是当前系统设计的统一入口，面向项目拥有者、开发者和测试者。
以当前工作区源码、配置、Flyway 迁移为事实依据；工作区包含尚未提交的修复，不能等同于某个已发布版本。
验收状态和遗漏见 [项目进度与缺口](project-status.md)，类、表、接口见 [代码与接口参考](code-reference.md)，
启动和验证见 [运行与测试](local-runtime-setup.md)。历史设计和修复记录见 [归档目录](archive/2026-10-25/README.md)。

## 目录

1. [产品目标与当前范围](#1-产品目标与当前范围)
2. [总体架构](#2-总体架构)
3. [模块职责](#3-模块职责)
4. [任务运行时](#4-任务运行时)
5. [社交回复与草稿审批](#5-社交回复与草稿审批)
6. [MCP 与工具审批](#6-mcp-与工具审批)
7. [内容与研究流程](#7-内容与研究流程)
8. [AI 路由与中转池](#8-ai-路由与中转池)
9. [记忆画像与规则生效](#9-记忆画像与规则生效)
10. [上下文与 RAG](#10-上下文与-rag)
11. [梦境复盘与记忆进化](#11-梦境复盘与记忆进化)
12. [前端控制台](#12-前端控制台)
13. [数据设计](#13-数据设计)
14. [安全边界](#14-安全边界)
15. [部署与配置](#15-部署与配置)
16. [恢复可观测性与验证](#16-恢复可观测性与验证)
17. [演进原则](#17-演进原则)

## 1. 产品目标与当前范围

PersonaOS 希望围绕主人身份，统一处理消息、社交回复、任务执行、内容生产、研究复盘和记忆积累。
高风险动作保留人的决策权，执行过程可追溯、失败后可恢复。

当前交付形态是 **单个 Spring Boot 后端 + React 管理控制台 + PostgreSQL + Redis**。
多 Agent 是同一应用内的不同 `AgentWorker`，并非多个独立进程。
已实现的主要入口是微信消息、管理 HTTP API、定时研究和控制台按钮。

当前可以描述为“可测试的个人 Agent 系统”，不能描述为已验收的全自动生产系统：

- 内容流水线具备脚本、视频审批、发布审批的状态链，已提供独立本地媒体 MCP 生成真实图文 MP4；外部平台仍需配置对应服务。
- 多步编排支持三步研究与有界动态 DAG，目标计划先审核，最多12节点，串行执行就绪节点。
- Telegram 已有轮询/webhook，飞书已有官方长连接/webhook，默认关闭且需要真实平台配置。
- RAG、LLM 摘要、记忆进化等能力需分别配置启用；默认启动不代表这些能力已经运行。
- 媒体服务可独立受限容器运行；图谱、关注联系人主动建议和S3兼容存储已加入，核心Agent仍共享JVM。

旧报告引用的根目录 `系统说明.txt` 当前工作区不存在。
本文从保留下来的设计与代码重建目标和边界，不能声称已经逐条验收那份原始需求。

## 2. 总体架构

技术基线：Java 17、Spring Boot 3.2.3、Maven、MyBatis-Plus、Flyway、PostgreSQL 16、Redis 7；
前端使用 React 18、TypeScript、Vite、TanStack Query、Zustand。
PostgreSQL 保存业务事实，Redis 提供任务唤醒与短期会话能力。

```mermaid
flowchart TB
    Owner[主人与联系人] --> Gateway[外部微信网关]
    Gateway --> Ingress[入站认证与消息转换]
    Console[React 控制台] --> Api[管理与查询 API]
    Timer[定时任务] --> Queue[TaskQueue]
    Ingress --> Queue
    Api --> Queue
    Queue --> DB[(PostgreSQL)]
    Queue --> Redis[(Redis 调度信号)]
    Redis --> Worker[TaskWorker]
    DB --> Dispatcher[TaskDispatcher]
    Dispatcher --> Worker
    Worker --> Agents[社交 / 主人命令 / 研究 / 执行 / 内容 / 计划]
    Agents --> Memory[记忆 / 上下文 / 认知]
    Agents --> AI[AiRouterService]
    AI --> Providers[模型 Provider 与动态中转池]
    Agents --> MCP[McpToolService / ToolGuard / 审批]
    MCP --> External[外部 MCP 服务]
    Agents --> DB
    Memory --> DB
    Api --> DB
```

图中箭头表示调用或数据流，不表示强事务。
外部网络调用不能与本地数据库提交组成一个原子事务，因此系统需要幂等键、执行 token 和未知结果核对。

## 3. 模块职责

Java 路径均位于 `src/main/java/com/personaos/`。

| 模块 | 职责与主要边界 |
| --- | --- |
| `wechat`、`channel`、`telegram`、`feishu`、`owner` | 入站转换、主人身份、统一出站；微信、Telegram和飞书有各自认证入口 |
| `security`、`security/tool` | 消息检查、入站令牌、管理令牌、工具风险与审计；不是操作系统权限隔离 |
| `runtime` | 入队、原子领取、租约、任务状态、重试、运行记录和断点 |
| `agent` | 按描述符分发任务，返回统一 `AgentRunResult` |
| `orchestration` | 兼容v1线性计划，v2动态DAG、审核、预算、四类Runner及恢复 |
| `social`、`approval` | 安全检查后生成社交草稿，等待主人批准、编辑或拒绝 |
| `cognition` | Easy Rules 短路规则、可选价值评分、经验查询接口 |
| `content`、`research` | 内容生产审批链、内部运行复盘与可选 RSS 来源 |
| `ai`、`ai/gateway` | 统一模型路由、候选中转验证、晋升、选择与熔断 |
| `persona` | 社交表达风格、环境信息；非社交 Agent 使用中立提示词 |
| `memory`、`memory/longterm` | 程序经验、显式事实、证据、画像、身份映射、治理与候选规则 |
| `context`、`rag` | 上下文预算、替换缓存、可选摘要和向量检索 |
| `dream` | 运行事实复盘、洞察与受限后续动作 |
| `config`、`infra`、`model` | 配置绑定、JSONB 映射、跨模块消息模型 |

禁止业务层直接调用具体模型 Provider；统一调用 `AiRouterService`。
外部工具统一经过 MCP 安全链。任务状态通过 `TaskSnapshotStore` 修改。

## 4. 任务运行时

### 4.1 入队与领取

`TaskQueue` 经 `TaskSubmissionStore` 在独立短事务中写提交键、QUEUED 快照、READY 与审计，
事务提交成功后才发送 Redis 队列信号，即使调用方有外层事务也保持这一接收边界。
快照包含 payload、priority、retryCount，使 Redis 信号丢失时 Dispatcher 仍能重建任务。
Redis 推送失败只告警，API 仍返回已接收 taskId；数据库提交失败不发信号、不返回接收成功。
管理提交的可选 Idempotency-Key 绑定服务端操作域与规范 JSON 载荷摘要；同键同参数返回原任务，
换参数返回 409。接收成功不代表任务执行完成，重放也不代表任务当前仍为 READY。
每日研究按服务器本地日期提供稳定键；无稳定网关 messageId 的微信提交仍按独立投递处理。
浏览器请求键只在该表单挂载期间保留，丢响应后原表单重试复用键；刷新或离开后需先核对任务列表。

Redis Worker 与 PostgreSQL Dispatcher 共用条件 UPDATE 原子领取；只有 READY 且无有效租约才能领取。
每次领取生成唯一持有者标识，心跳续租，过期 RUNNING 回收成 READY。
最终结果和重试提交必须匹配当前持有者与未过期租约。

### 4.2 生命周期

```mermaid
stateDiagram-v2
    [*] --> QUEUED
    QUEUED --> READY
    READY --> RUNNING
    RUNNING --> READY: 重试或租约回收
    RUNNING --> SUSPENDED: 等待审批
    SUSPENDED --> RESUMED: 决策回流
    RESUMED --> READY: 后续需继续执行
    RESUMED --> DONE: 已有成功结果
    RUNNING --> DONE
    RUNNING --> FAILED
    SUSPENDED --> FAILED
    RUNNING --> BLOCKED
    BLOCKED --> READY
    DONE --> ARCHIVED
    FAILED --> ARCHIVED
```

图展示常用路径；完整白名单以 `TaskTransitionPolicy` 为准。
`TaskStatus` 表示生命周期，`TaskStep` 表示当前业务阶段，`TaskRun` 表示一次执行尝试，三者不可混用。
不存在通用的“随意修改状态”控制台入口；业务回调负责各自的恢复路径。

### 4.3 持久化计划

PlanExecutor 按持久 schema_version 分流：历史v1使用 PlanStore，新研究/目标任务使用 DagPlanEngine 与 PlanV2Store。
三步研究为采集→AI生成结构报告→校验落库。目标任务优先选择已确认同域相关经验，其次静态模板，最后模型规划。
模型输出校验失败最多修正一次；计划持久化后审核，执行中结构冻结。

DAG最多12节点，支持 INTERNAL、AI_CALL、TOOL_CALL、APPROVAL_GATE。
依赖图无环，输入引用只能读取显式依赖输出，首版工具参数必须在计划中明确声明。
稳定拓扑顺序串行执行就绪节点；活动预算10分钟，覆盖规划、Runner和批准后的工具调用；每步最多120秒和额外两次重试，等待审批不计时。
步骤attempt token与期限保护迟到写入；崩溃重跑保留累计预算。终态和经验outbox同事务。

任务、计划、步骤按固定顺序锁定，网络和Runner在事务外。计划审批不代替工具外发审批。
PlanApprovalRecoveryJob扫描持久审批结果，覆盖早到通知和重启；旧DONE节点不再次执行。
LongTaskEngine为历史兼容类，不作为新业务入口。

## 5. 社交回复与草稿审批

普通消息经 `SocialReplyPipeline` 依次执行：

1. 消息安全检查；记录聊天消息，尝试提取长期事实。
2. 认知硬规则；可选价值评分。拒绝则停止，风险挂起则返回 RISK_REVIEW。
3. 加载最近聊天、长期记忆、环境信息及可选 RAG。
4. 上下文预算优化；只在此社交路径拼入人格风格。
5. 调用 AI 路由，保存草稿并通知主人；任务进入 SUSPENDED。

AI 不可用时社交路径可能生成明确的降级文案草稿，仍需主人确认。
主人命令单独分流，校验通道和主人身份后交 `DraftService` 处理。

草稿支持批准、编辑后发送、拒绝及超时补偿。
批准先以条件更新争取 PENDING → SENDING，再进行外部发送；成功后 SENT。
发送中崩溃或结果不明进入 UNKNOWN，不能自动当作未发送而重发。
核对主人真实发送结果后再完成任务，保留原审批记录。
微信网关只有明确支持 requestId 幂等时才允许启用发送重试。
指定会话 Windows 网关将已采集事件与发送日志保存到独立 SQLite，后端任务状态仍由 PostgreSQL 管理。
新网关启用 `gateway-strict-response`，仅接受匹配 requestId 的 SENT 回执，模拟或未知结果不记成功；
本机消息回显只证明客户端接受，不证明对方送达/已读。窗口控件身份不提供跨重启补收保证。

RISK_REVIEW 使用独立复核记录，TaskResultCommitter 将记录与挂起同事务提交。批准绑定载荷与策略版本，只允许生成待审草稿。
SocialWriteStore以任务业务键去重消息/草稿；通知outbox持久化，UNKNOWN需核对。管理草稿页面与主人命令共用DraftService。

## 6. MCP 与工具审批

### 6.1 风险策略

`McpToolService → ToolGuard → ToolRiskPolicy / ApprovalPolicy → 审计` 是强制边界。
工具发现返回不可变快照；同名歧义工具不进入可调用集合。

| 风险 | 默认决策 |
| --- | --- |
| L0 公开只读、L1 私有只读 | 审计后允许 |
| L2 生成草稿、L3 外部写 | 创建待审批记录 |
| L4 高危操作 | 拒绝 |
| 未登记工具 | 默认 L3，需要审批 |

审批时重新核对工具与策略，不能因为曾经创建过审批就绕过当前安全配置。

### 6.2 执行与未知结果

```mermaid
sequenceDiagram
    participant A as Agent
    participant M as MCP 安全链
    participant D as PostgreSQL
    participant O as 主人
    participant T as 外部工具
    A->>M: 工具请求与稳定操作键
    M->>D: 审计并创建 PENDING
    M-->>O: 等待审批
    O->>M: 批准
    M->>D: PREPARING + 执行 token
    M->>M: 重新核对策略与发现结果
    M->>D: 提交 EXECUTING
    M->>T: 单次调用
    alt 结果明确
        M->>D: EXECUTED 或 FAILED + 历史
        M-->>A: 决策事件
    else 外发结果不明
        M->>D: UNCERTAIN
        O->>M: 依据外部事实核对 + 当前 token
        M->>D: 成功、失败或回到 PENDING
    end
```

PREPARING 超时可回 PENDING；EXECUTING 超时、断连或无效响应保守进入 UNCERTAIN。
确认未执行后回 PENDING，仍需重新批准；核对本身不触发外发。
执行 token 防止过期页面或旧执行尝试覆盖新状态。
状态与 `tool_approval_transition` 同事务写入，待通知标记支持事件重投，监听器应允许重复事件。

Execution 和 Content 按任务、Agent、业务步骤提供稳定操作键，防重复建审批及改变同键参数。
无稳定键的兼容接口不具有通用请求幂等能力。

HTTP客户端支持direct-json-rpc和streamable-http。后者提供initialize、会话、JSON/SSE响应和列表分页。
禁自动重试与重定向，调用上限45秒、响应上限1MiB，未知工具结果不因会话重建而重放。

## 7. 内容与研究流程

### 7.1 内容生产

内容请求入队 CONTENT_PRODUCTION，AI 生成脚本并保存 `content_piece`。
视频生成请求走 MCP 审批，成功后记录 videoUrl，并发起**独立的发布审批**。
发布批准且工具明确成功后记录 publishUrl 与 PUBLISHED。
`task_checkpoint` 保存已完成阶段和审批关联，`ContentToolApprovalListener` 消费决策，
`ContentApprovalReconcileJob` 弥补回调早到、进程重启或监听失败的窗口。

本地 `LocalContentMcpServerController` 默认关闭，仅用于验证调用链，
`local-video://` 等结果不能作为真实视频产物或平台发布的验收证据。

### 7.2 研究与计划试点

每日定时创建 RESEARCH_DAILY_REVIEW，由 `DailyReviewService` 聚合任务、审批、工具等运行事实并落库。
可选 `ResearchSource`/RSS 提供只读外部材料，失败不能升级为外部写权限。
手工研究流水线走 RESEARCH_PIPELINE，再调用 AI 提炼行动建议。
主动发现器支持关注联系人未互动提醒和已配置订阅源的主题匹配，持久建议经主人确认才创建目标任务。默认14天阈值、7天冷却、每日5条；调度默认关闭。

## 8. AI 路由与中转池

首选为调用方建议路由或 `personaos.ai.active`。
首选缺配置或失败时，按以下顺序尝试已配置且支持当前请求的 Provider：

```text
deepseek → openai → claude → glm → gemini → ollama → gateway_pool
```

路由返回实际 route 与 success，业务层必须区分有效产物和不可用结果。
代码包含这些适配器，不表示各模型账户、配额、网络或模型名称已经实测可用。

动态中转分为候选池 `ai_gateway_candidate` 与生产池 `ai_gateway_endpoint`：
人工导入 → 验证 OpenAI-compatible chat → 晋升 → 启用 → 参与路由。
选择策略包含优先级、权重、有限次数尝试和失败熔断。
候选验证和晋升属于管理操作；自动爬取中转仍是扩展点。

API key 使用 `SecretCryptoService` 加密保存，管理查询展示指纹。
`PERSONAOS_SECRET_MASTER_KEY` 应稳定保管；丢失后不能靠数据库备份恢复密钥明文。
候选 URL 可由管理员输入，部署时仍应限制服务网络出口；不把管理令牌等同于网络隔离。

## 9. 记忆画像与规则生效

### 9.1 事实与身份

聊天原文保存在 `chat_message`；`ExplicitFactExtractor` 仅抽取显式身份、偏好、约束等事实。
`SensitiveMemoryFilter` 过滤敏感内容，`memory_item` 保存事实，`memory_evidence` 关联来源。
`MemoryProfileProjector` 聚合轻量画像，召回日志记录 task、主体、命中 ID 与上下文。

主体由 owner、subjectType、subjectId 标识。
联系人/群优先使用 ACTIVE 的 `external_identity` 映射，未配置映射则回退 `CHANNEL:externalId`。
这已经具备手工跨平台映射能力，尚非自动身份识别或统一联系人合并系统。

治理支持查看事实、证据、画像、召回、身份映射，及软状态修改。
MemoryFactStore 以独立短事务提交事实、证据、原子来源增量和确定性画像。
先取得主体事务锁，再按 ID 顺序锁定事实，画像更新也持有行锁；治理、规则确认和进化使用相同锁顺序。
同一消息证据重投不增加来源/置信度，无 chatMessageId 的调用按独立观察计数。
V22 约束完整 owner/subject/type/scope/原文的 ACTIVE 唯一性，null scope 与空串不同；
保留大小写和空白，摘要索引发生冲突时应用复核原文，无法匹配则报错。
提取/敏感过滤在事务外；确定性画像仅使用过滤事实，来源引用对应当前实际事实。
可选外部分析在事务外执行，以画像版本 CAS 回填，旧结果丢弃。
这些契约已有代码和回归，真实 PostgreSQL 并发及迁移尚待验收。

### 9.2 程序经验

ExecutionLearningService消费计划终态outbox，每个planId只计一次。原子累计成功/最终失败、耗时与已测量token，未知用量保持null。
经验保留原提示、参数、输入引用和owner范围，以目标+原路径指纹聚合；V31旧改写经验退出自动复用。
经验保留版本和owner范围；只推荐已确认、成功、兼容且目标相似度至少0.5的模板，无匹配回退静态计划。
历史自由文本不执行；具体工具参数脱敏后标为仅观察。社交/主人命令和少于三步的流程继续排除。
控制台可查询路径、来源、统计和确认状态，计划详情显示实际采用的pathId与选择原因。

### 9.3 候选规则

候选初始 PENDING_REVIEW，拒绝后 REJECTED；批准但未生效为 APPROVED，成功生效为 ACTIVATED。
审核锁定候选，生效与审核共用事务，重复相同决策返回原记录，相反终态决策拒绝覆盖。

- FACT_PATTERN：锁定并核对来源 owner、主体、内容和 ACTIVE 状态，提升确认事实。
- PROCEDURAL_PATH：新候选绑定来源 ID 和路径快照；历史候选按保存路径匹配。
  来源改变则不生效，不能换成当前排名更高的另一条路径。
- DREAM_INSIGHT：仅记录确认与激活审计，后续动作仍需人工或专门实现。

候选确认不会向 Easy Rules 注入任意可执行代码，也不会自动获得外部写权限。

## 10. 上下文与 RAG

上下文由环境、历史消息、长期事实和可选 RAG 块组成。
`ContextOptimizer` 使用 token 估算和四级水位线：不压缩 → 裁剪 → 占位替换 → 旧内容摘要。
STRICT 保护当前关键输入，近期窗口和历史用户消息有独立预算。
替换缓存按 owner/session 等坐标隔离，目前为内存实现，重启丢失。

`LlmContextSummarizer` 已实现，默认关闭；启用后经 AI 路由调用并受超时约束。
关闭、失败或无有效摘要时不应注入伪造的模型回复。

RAG 默认关闭，启用需安装 pgvector、执行 `db/optional/rag_pgvector.sql`、配置一致的向量维度。
默认 placeholder 是确定性哈希，不能验证语义效果；真实向量选择 Ollama 或 OpenAI-compatible embedding。
RAG可选升级增加owner、visibility和subject坐标。社交召回仅当前主体私有与同owner共享知识；OWNER_PRIVATE及历史无owner资料只供管理查询。
ConversationKey把owner、通道、群/联系人及外部ID组成隔离会话键。知识图谱以确认事实/身份投影，推断关系保留来源且需审核。

## 11. 梦境复盘与记忆进化

| 流程 | 当前行为 | 默认调度 |
| --- | --- | --- |
| 梦境复盘 | 收集运行事实、确定性规则生成洞察，不自动批准建议 | 每天 03:30 |
| 记忆进化 | 精确/相似合并、软遗忘、生成候选规则；默认关闭 | 启用后每天 04:00 |
| 研究复盘 | 入队生成运行报告 | 每天 07:00 |

cron 未指定 zone，实际使用应用运行环境时区，部署时必须明确设置。
梦境批准后，过期草稿补偿是当前允许执行的安全动作；其他建议转候选。
它不是自主修改画像或自动修复系统的通用代理。

梦境审核通过 DreamActionStore 行锁保护，终态不可覆盖；批准与 PENDING 动作一起落库。
动作有独立状态、5 分钟尝试期限和 token；候选创建/完成同事务，草稿补偿在事务外幂等执行。
恢复器每 60 秒领取 PENDING 或过期 RUNNING，FAILED 需管理接口显式重试。
旧批准但无法确认动作结果的记录标为 LEGACY_REVIEW，不自动重放历史动作；存量重复待审提醒保留为 SUPERSEDED。
V20 增加这些字段与约束，真实升级和并发用例仍待 Docker 验证。
MemoryEvolutionStore 对每个簇/遗忘决定独立提交：状态、证据、计数、画像与审计失败一起回滚。
合并复制去重来源到保留项，保留旧事实及原附件，计数为无键观察残余加去重来源。
相似合并不跨 owner/subject/type/scope，跳过人工确认事实，保持计算时的簇心；
遗忘锁后重读确认状态与访问统计。人工状态修改和规则确认同步重建画像，异常不吞掉。
V22 升级会审计原始事实/附件、重挂重复来源并重写画像引用；不删除重复事实，确认属性与最高置信度保留。
默认关闭记忆进化是保守开关，不代表相应实现已通过实际长期数据验证。

## 12. 前端控制台

前端是管理客户端，不承担任务事实存储。TanStack Query 查询后端，Zustand 保存页面选择等本地 UI 状态。
开发时 Vite 将 `/api` 代理到后端 7824；生产部署需要静态托管与同源反向代理。

| 页面 | 当前操作 |
| --- | --- |
| 系统概览、任务流转 | 状态统计、任务列表、运行/事件详情、提交 Execution 工具任务 |
| 审批队列、MCP | 工具批准/拒绝、直接工具请求、执行未知结果核对 |
| 人格面具、用户画像 | 查看配置面具与画像；并非可自由编辑的多租户人格平台 |
| 记忆治理 | 事实软状态、召回记录、身份查看、候选确认/拒绝和生效重试 |
| AI 路由、中转池 | Provider 展示；候选录入、验证、晋升与生产 endpoint 管理 |
| 梦境复盘 | 手工运行、洞察查看、批准/拒绝 |
| 内容生产 | 提交主题、查看脚本与产物状态；工具审批控制后续外部动作 |
| RAG 检索 | 手工导入文本与检索 |
| 每日复盘 | 查看报告、触发研究流水线 |

控制台通过 `/api/console/session` 验证管理/可选 MCP 审批令牌，后端保存摘要与权限，
浏览器使用 HttpOnly、SameSite=Strict 的会话 Cookie；刷新与切页复用会话，原始令牌不进入浏览器存储或 URL。
会话在 30 分钟无请求后过期，后端重启不保留；令牌轮换使对应权限失效。浏览器变更请求携带 CSRF 头。
请求错误由 API 层解析、页面展示；后端离线会明确显示不可用状态。
任务断点、证据详情、进化日志、身份编辑和独立发布已有控制台入口；新增计划图、风险/草稿治理、图谱、主动建议和媒体资产。
页面中的推导 agent/risk/channel 字段与占位指标不能作为后端审计事实。

## 13. 数据设计

默认 Flyway V1–V32 共创建 40 张业务表；`flyway_schema_history` 由 Flyway 自行维护。
完整迁移清单与表索引见 [代码与接口参考](code-reference.md)。

| 数据域 | 表 |
| --- | --- |
| 消息与草稿 | `chat_message`、`draft_message` |
| 任务事实与审计 | `task_snapshot`、`task_submission`、`task_state_transition`、`task_run`、`task_event`、`task_checkpoint` |
| 计划 | `task_plan`、`task_plan_step` |
| 工具调用 | `tool_call_audit`、`pending_tool_call`、`tool_approval_transition` |
| 记忆与治理 | `procedural_memory`、`memory_item`、`memory_evidence`、`memory_profile`、`memory_recall_log`、`external_identity`、`hypothesis_rule`、`memory_evolution_log` |
| 业务产物 | `research_report`、`dream_insight`、`content_piece` |
| AI 中转 | `ai_gateway_candidate`、`ai_gateway_endpoint` |

可选 `rag_document` 不在默认迁移中。
taskId 关联运行、断点、审批和产物；planId 关联步骤；pendingId 关联审批历史和内容续跑。
这些是业务关系，不代表每条关系都有数据库外键或唯一约束。
JSONB 存结构化载荷；Java Map 与 String 使用匹配的类型处理器。
状态事实和业务关键写入需要事务，旁路审计的失败隔离不能替代事务完整性。

已有迁移不可改写；新增字段和索引必须新增 Flyway 版本。
遗留 `src/main/sql/personaos.sql` 不能再作为启动建库入口。

## 14. 安全边界

| 边界 | 当前实现与限制 |
| --- | --- |
| 微信网关入站 | `X-PersonaOS-Gateway-Token`；这是共享令牌，非每次请求签名与防重放协议 |
| 普通消息 | 注入、长度、名单与危险内容检查；主人身份也不能绕过前置消息检查 |
| 管理 API | AdminHttpGuard 校验直接管理令牌或有效控制台会话；默认未配置返回 503，错误返回 403 |
| MCP API | 要求有效审批令牌或具备审批权限的会话；业务审批仍独立执行，禁用功能仍返回 MCP_DISABLED |
| 任务查询 / 研究日报 / 面具 / Provider 列表 | SensitiveQueryFilter 前置调用 AdminHttpGuard；未配置返回 503，不匹配返回 403 |
| 工具动作 | 风险分级、审批、执行 token、审计；不是沙箱，也不限制 Java 进程自身权限 |
| 部署模式 | `prod` 缺管理或微信入站令牌时拒绝启动；默认仅绑定 127.0.0.1；prod 不允许本机免令牌 |
| 本机免令牌 | `PERSONAOS_CONSOLE_LOCAL_ACCESS` 默认 false；仅 dev、明确回环绑定及无转发头的本机请求可用，浏览器写入仍需 CSRF |

空白名单当前允许非群聊消息进入后续检查，部署者应明确联系人策略。
当前是单主人系统，控制台令牌登录不提供多用户账户、角色 RBAC、多租户授权或通用请求限流体系。
生产反向代理还需负责 TLS、访问限制与必要限流。
默认回环监听减少暴露面，不能代替 API 身份验证。

## 15. 部署与配置

默认Compose启动PostgreSQL/Redis；compose.app.yml补后端、前端和可选媒体/MinIO，compose.vector.yml为可选pgvector覆盖。
后端默认 `127.0.0.1:7824`，PostgreSQL 本机端口 5433，Redis 6379，前端开发端口 5173。
应用没有自动读取 `.env` 的加载器；IDE、服务管理器或启动进程必须注入环境变量。
切换 prod 后数据库/Redis 参数也必须显式提供，不能假设仍加载 dev 配置。

最低可测试部署需数据库、Redis、管理令牌；社交链路还需网关入站令牌、主人身份、出站网关和可用模型。
MCP、RAG 等按 [启用清单](local-runtime-setup.md#能力启用清单) 另行配置。
已提供镜像、CI、备份与隔离恢复脚本；环境演练证据见实施记录，不把配置存在等同于已上线。

## 16. 恢复可观测性与验证

任务状态、状态迁移、执行尝试、事件、断点、工具审计、审批历史和召回日志共同支撑排障。
排障首先按 taskId，再关联 draftId、pendingId、planId 和执行 token。
`GET /api/wechat/health` 只是存活提示，不验证数据库、Redis、模型、网关和 MCP 全部正常。
不要用控制台“在线”标签替代端到端健康验证。

历史代码回归记录为 2026-10-25：426 项中 406 通过、20 项 PostgreSQL 用例因 Docker 不可用跳过；
前端生产构建与 Maven 打包成功。它证明该工作区可构建及既有自动测试通过，不能证明真实数据库和外部服务验收通过。
A/B/D 批代码修补的测试与数据库环境跳过情况见项目进度；文档校验不代替功能测试。

一周连测前需固定版本和配置，完成 PostgreSQL 用例、真实消息/审批/MCP 联调以及恢复场景演练。
未恢复的 SUSPENDED、UNKNOWN、UNCERTAIN 必须进入核对列表，不能当作已完成。

## 17. 演进原则

先解决 [项目进度与缺口](project-status.md) 中的正确性和权限遗漏，再扩展功能。
动态规划、程序经验接线和新消息通道应继续复用现有状态源、安全链与审计，不引入第二套任务事实。
新增副作用前同时定义幂等、未知结果、人工核对和业务补偿。
每次行为变化同步修改本设计的相关段落和进度表；独立事故、审计及决策保留为历史证据。


## 18. 学习与产物

十章学习材料见 [learning/README.md](learning/README.md)，真实本地实验见 [local-lab](learning/local-lab.md)。
本地媒体使用官方MCP Python SDK、Pillow与固定FFmpeg参数生成真实图文视频；asset://标识可同步为受保护的业务资产。
文件存储默认启用，S3适配器可选，下载需要管理令牌且验证路径、大小与校验摘要。local-library仅表示本地作品库。
