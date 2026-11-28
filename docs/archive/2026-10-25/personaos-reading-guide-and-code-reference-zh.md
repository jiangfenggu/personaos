> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 阅读顺序与代码/数据表详解

> 适用对象：刚接手 PersonaOS 的你，或之后被你拉进来的 AI/开发者。
> 目标：先知道应该按什么顺序看文档和代码，再能查清每个类做什么、谁调用它、主要方法是什么、哪些表被谁使用。
> 规模说明：本文按打印阅读约 30 页以上的密度编写。Markdown 没有固定页数，本文件用“阅读路线 + 架构链路 + 全类索引 + 全表索引 + 排障路线”的方式覆盖主要信息。
> 更新时间：2026-06-18，基于当前工作区 `C:\projects\personaos` 的代码与迁移脚本。

## 目录

1. [先给结论：应该怎么看](#1-先给结论应该怎么看)
2. [阅读前必须建立的系统心智模型](#2-建议先建立的系统心智模型)
3. [文档阅读顺序](#3-文档阅读顺序)
4. [代码阅读顺序](#4-代码阅读顺序)
5. [核心业务链路](#5-核心业务链路)
6. [包与类详解](#6-包与类详解)
7. [数据表详解](#7-数据表详解)
8. [表到业务链路的反查](#8-表到业务链路的反查)
9. [测试应该怎么看](#9-测试应该怎么看)
10. [常见修改任务的阅读路线](#10-常见修改任务的阅读路线)
11. [当前结构的边界和注意事项](#11-当前结构的边界和注意事项)
12. [建议的日常读代码方法](#12-建议的日常读代码方法)

## 1. 先给结论：应该怎么看

不要从文件树第一层开始逐个点开。PersonaOS 现在已经不是一个“简单微信自动回复项目”，而是一个围绕任务运行时、审批、长期记忆、上下文压缩、AI 路由、MCP 工具安全和复盘机制展开的个人 Agent 系统。最有效的阅读方式是先读“主链路”，再读“运行时内核”，最后读“能力模块”。

推荐顺序如下：

1. 先读 [docs/personaos-code-map-zh.md](personaos-code-map-zh.md)。这份是代码地图，帮助你建立三条主链路。
2. 再读 [docs/personaos-architecture.md](personaos-architecture.md)。它告诉你目标架构和当前实现之间的差距。
3. 接着读 [docs/task-state-machine-postgres.md](task-state-machine-postgres.md)。任务状态机是系统的骨架，不懂它后面会看不懂审批、补偿、复盘。
4. 再读 [docs/personaos-memory-system-design-2026-06-06.md](personaos-memory-system-design-2026-06-06.md)。长期记忆和上下文压缩是回复质量的核心。
5. 最后读本文。本文是“查字典 + 路线图”，适合边看代码边反查。

代码阅读顺序推荐：

1. `WechatController`：外部消息怎么进系统。
2. `TaskQueue`：消息怎么变成任务。
3. `TaskSnapshotStore`、`TaskWorker`、`TaskDispatcher`：任务怎么可靠执行、怎么恢复。
4. `AgentWorker` 及四个 Worker：任务类型怎么分派到具体 Agent。
5. `SocialReplyPipeline`：普通社交回复完整链路。
6. `DraftService`：为什么生成的是草稿，主人 y/n/e 如何恢复任务。
7. `LongTermMemoryService`、`ContextAssembler`、`ContextOptimizer`：上下文和记忆怎么进入 prompt。
8. `AiRouterService` 和 provider：AI 调用怎么路由。
9. `DreamInsightService`、`DailyReviewService`：系统如何复盘自己的运行数据。
10. `McpToolService`、`ToolGuard`、`ToolApprovalService`：工具调用为什么必须过安全和审批。

一句话记住：**入口只负责接收，运行时负责可靠执行，Agent 负责业务，审批负责人控，记忆负责长期上下文，复盘负责让系统以后变好。**

## 2. 建议先建立的系统心智模型

### 2.1 PersonaOS 的真实主线不是“收到消息就调 AI”

当前代码的真实主线是：

```text
外部消息
-> 安全检查
-> 创建任务
-> PostgreSQL 写任务事实
-> Redis 只做唤醒信号
-> Worker/Dispatcher 领取任务
-> Agent 执行业务
-> 生成草稿
-> 主人审批
-> 外发
-> 写运行审计
-> 夜间复盘和长期记忆更新
```

所以你看代码时要避免一个误区：不要把 `AiRouterService` 当成中心。AI 调用只是社交链路中的一个步骤。真正的中心是 `runtime` 包里的任务状态机和可恢复执行模型。

### 2.2 Redis 和 PostgreSQL 的分工

当前系统有一个非常重要的不变量：

```text
Redis 是信号和短缓存，PostgreSQL 是事实源。
```

含义是：

- Redis 队列丢了，`TaskDispatcher` 仍能从 `task_snapshot` 扫描 READY 任务恢复。
- Redis 草稿 TTL 过了，`draft_message` 仍保留草稿与审批状态。
- Redis 会话上下文只是短期辅助，聊天事实在 `chat_message`。
- 调度状态、运行审计、记忆、草稿、工具审计都在 PostgreSQL。

看任何涉及可靠性的代码，都先问：这段逻辑有没有把事实写进 PostgreSQL？如果只有 Redis，那它应该只是缓存或唤醒信号。

### 2.3 人格只应该在社交回复里使用

系统里有 `PersonaService`，但它不是所有 Agent 的通用 prompt 装饰器。当前设计意图是：

- 社交回复可以使用人格和环境上下文。
- 研究、复盘、工具执行、调度、安全、记忆治理应该保持中立。
- 内容 Agent 目前生成中立脚本，不应该套社交人格。

因此你看到 `PersonaService` 被非社交链路调用时，要提高警惕。

### 2.4 审批不是 UI 功能，而是系统安全边界

`DraftService` 和 `ToolApprovalService` 都是“人在回路”的实现：

- 社交回复先生成草稿，由主人 y/n/e 决定是否发送。
- 工具调用中风险或高风险操作先进入 `pending_tool_call`，等待主人批准。

这不是体验层的小功能，而是防止系统越权执行的核心边界。

### 2.5 记忆系统不是聊天记录

`chat_message` 是原始证据，长期记忆表是被提炼和治理过的结构：

- `memory_item`：原子事实。
- `memory_evidence`：事实来自哪里。
- `memory_profile`：对联系人/主体的聚合画像。
- `memory_recall_log`：某次回复召回了哪些记忆。
- `external_identity`：跨平台身份映射。

看记忆代码时，不要只问“有没有存消息”，要问“有没有把消息变成可追溯、可治理、可召回的事实”。

## 3. 文档阅读顺序

### 3.1 第一轮：只建立全局感

第一轮不要纠结每个字段。目标是知道“系统有哪些块，块之间怎么流动”。

| 顺序 | 文档 | 阅读目标 |
|---:|---|---|
| 1 | [docs/personaos-code-map-zh.md](personaos-code-map-zh.md) | 看三张主链路图：微信消息、任务调度、长期记忆。 |
| 2 | [docs/personaos-architecture.md](personaos-architecture.md) | 理解目标九模块架构和当前代码级架构。 |
| 3 | [docs/task-state-machine-postgres.md](task-state-machine-postgres.md) | 理解任务状态、流转白名单、为什么状态必须落 PostgreSQL。 |
| 4 | [docs/message-channel-adapter-update-2026-06-06.md](message-channel-adapter-update-2026-06-06.md) | 理解 `MessageChannel` 抽象和多平台出口。 |
| 5 | [docs/runtime-audit-and-draft-compensation-2026-06-06.md](runtime-audit-and-draft-compensation-2026-06-06.md) | 理解任务审计、草稿超时补偿、运行事实如何回流。 |

第一轮结束后，你应该能回答：

- 消息从哪里进入？
- 任务为什么要写 `task_snapshot`？
- Worker 和 Dispatcher 有什么区别？
- 草稿为什么要审批？
- 复盘和记忆从哪些表读数据？

### 3.2 第二轮：读设计差距和改造计划

第二轮的目标是理解“现在为什么长这样，下一步应该怎么演进”。

| 顺序 | 文档 | 阅读目标 |
|---:|---|---|
| 1 | [docs/personaos-gap-analysis-2026-06-14.md](personaos-gap-analysis-2026-06-14.md) | 看当前实现和目标之间的缺口。 |
| 2 | [docs/personaos-execution-plan-2026-06-14.md](personaos-execution-plan-2026-06-14.md) | 看后续执行计划。 |
| 3 | [docs/personaos-memory-system-design-2026-06-06.md](personaos-memory-system-design-2026-06-06.md) | 看长期记忆设计思想和数据模型。 |
| 4 | [docs/superpowers/specs/2026-06-08-context-compression-design.md](../../superpowers/specs/2026-06-08-context-compression-design.md) | 看上下文压缩设计。 |
| 5 | [docs/superpowers/specs/2026-06-06-message-channel-design.md](../../superpowers/specs/2026-06-06-message-channel-design.md) | 看通道抽象设计。 |

第二轮结束后，你应该能判断：

- 哪些模块是已实现，哪些只是占位。
- 哪些实现是为了支撑未来多 Agent、多平台、多工具。
- 哪些表或类是为了审计和复盘，不是当前主链路必须步骤。

### 3.3 第三轮：按改动目标读文档

如果你不是为了整体学习，而是为了改某块功能，可以直接按目标读：

| 我想做什么 | 先读文档 | 再看代码 |
|---|---|---|
| 改任务调度 | `task-state-machine-postgres.md` | `TaskQueue`、`TaskWorker`、`TaskDispatcher`、`TaskSnapshotStore` |
| 改社交回复 | `personaos-code-map-zh.md` | `SocialReplyPipeline`、`CognitionEngine`、`DraftService` |
| 改审批 | `runtime-audit-and-draft-compensation-2026-06-06.md` | `DraftService`、`OwnerCommandDetector` |
| 改记忆 | `personaos-memory-system-design-2026-06-06.md` | `LongTermMemoryService`、`MemoryProfileProjector` |
| 改上下文压缩 | `2026-06-08-context-compression-design.md` | `ContextAssembler`、`ContextOptimizer` |
| 改 RAG | `local-runtime-setup.md` 和本文 RAG 表部分 | `RagService`、`EmbeddingService` |
| 改 MCP 工具 | `personaos-architecture.md` 的 MCP 部分 | `McpToolService`、`ToolGuard`、`ToolApprovalService` |

## 4. 代码阅读顺序

### 4.1 第一条代码路线：微信消息到草稿

这是最重要的业务路线。按这个顺序读：

1. `src/main/java/com/personaos/wechat/controller/WechatController.java`
2. `src/main/java/com/personaos/wechat/MessageConverter.java`
3. `src/main/java/com/personaos/security/aspect/SecurityAspect.java`
4. `src/main/java/com/personaos/security/SecurityFilter.java`
5. `src/main/java/com/personaos/approval/service/OwnerCommandDetector.java`
6. `src/main/java/com/personaos/runtime/TaskQueue.java`
7. `src/main/java/com/personaos/runtime/TaskWorker.java`
8. `src/main/java/com/personaos/agent/SocialAgentWorker.java`
9. `src/main/java/com/personaos/social/SocialMessageHandler.java`
10. `src/main/java/com/personaos/social/SocialReplyPipeline.java`
11. `src/main/java/com/personaos/approval/service/DraftService.java`

这一轮你要重点看：

- HTTP 入口如何尽快返回 `taskId`。
- 主人命令和普通消息如何分流。
- 普通消息为什么不直接发送，而是生成草稿。
- 草稿 ID 如何被写回任务状态。

### 4.2 第二条代码路线：任务状态机和可恢复执行

按这个顺序读：

1. `TaskTypes`
2. `TaskStatus`
3. `TaskStep`
4. `TaskTransitionPolicy`
5. `TaskState`
6. `TaskStateMapper`
7. `TaskSnapshotStore`
8. `TaskRunStore`
9. `TaskEventStore`
10. `TaskWorker`
11. `TaskDispatcher`
12. `TaskQueryService`
13. `TaskQueryController`

这一轮你要重点看：

- 状态写入为什么都要走 `TaskSnapshotStore`。
- `TaskStateMapper.tryClaim` 为什么用条件 UPDATE。
- Worker 从 Redis 拿任务，Dispatcher 从 PostgreSQL 扫任务，两者如何避免重复执行。
- `task_run` 和 `task_event` 记录的粒度有什么区别。

### 4.3 第三条代码路线：长期记忆和上下文压缩

按这个顺序读：

1. `ChatMessageService`
2. `LongTermMemoryService`
3. `MemorySubjectResolver`
4. `ExplicitFactExtractor`
5. `SensitiveMemoryFilter`
6. `MemoryProfileProjector`
7. `MemoryRecallLogStore`
8. `ContextBlock`
9. `ContextPart`
10. `ContextAssembler`
11. `ContextBudget`
12. `ContextOptimizer`

这一轮你要重点看：

- 用户消息如何从原始聊天变成长期事实。
- 事实如何挂证据。
- 画像如何重建。
- 召回出来的记忆如何转换成上下文块。
- 压缩器如何保护用户当前输入和关键系统块。

### 4.4 第四条代码路线：AI 路由和 provider

按这个顺序读：

1. `AiRequest`
2. `AiChatResult`
3. `AiProvider`
4. `AiRouterService`
5. `ClaudeService`
6. `DeepSeekService`
7. `OllamaProvider`
8. `AiProviderController`

这一轮你要重点看：

- 业务调用方只调用 `AiRouterService.chat`。
- provider 如何声明能力、模型、云/本地属性。
- 路由失败时是否有 fallback。
- 哪些链路要求云模型，哪些可以本地模型。

### 4.5 第五条代码路线：MCP 和工具安全

按这个顺序读：

1. `RiskLevel`
2. `ToolCallRequest`
3. `ToolRiskPolicy`
4. `ApprovalPolicy`
5. `ToolAuthorization`
6. `ToolCallAuditStore`
7. `ToolGuard`
8. `McpToolRegistry`
9. `McpToolService`
10. `ToolApprovalService`
11. `McpController`

这一轮你要重点看：

- 工具调用为什么不能直接执行。
- `ToolGuard.authorize` 如何决定 ALLOW、REQUIRE_APPROVAL、DENY。
- 需审批工具如何进入 `pending_tool_call`。
- 审计如何写入 `tool_call_audit`。

### 4.6 第六条代码路线：复盘和内容 Agent

按这个顺序读：

1. `DreamInputCollector`
2. `DreamEngine`
3. `DreamInsightService`
4. `NightlyDreamJob`
5. `DailyReviewService`
6. `DailyResearchJob`
7. `ContentPipelineService`
8. `ContentController`

这一轮你要重点看：

- 复盘读的是运行事实，不是自由发挥。
- dream 生成的是待审核洞察，不自动执行。
- research 当前是系统内部日报，不是互联网研究。
- content 当前只做选题到中立脚本，视频合成和发布还没闭环。

## 5. 核心业务链路

### 5.1 微信消息到草稿审批

```mermaid
sequenceDiagram
    autonumber
    participant Gateway as 微信/外部网关
    participant Controller as WechatController
    participant Security as SecurityAspect/SecurityFilter
    participant Queue as TaskQueue
    participant Snapshot as TaskSnapshotStore
    participant Worker as TaskWorker/TaskDispatcher
    participant Agent as SocialAgentWorker
    participant Pipeline as SocialReplyPipeline
    participant AI as AiRouterService
    participant Draft as DraftService
    participant Channel as MessageDeliveryService

    Gateway->>Controller: POST /api/wechat/message
    Controller->>Security: @SecureCheck
    Security-->>Controller: 放行或拒绝
    Controller->>Queue: submitSocialReply / submitImmediate
    Queue->>Snapshot: 保存 task_snapshot
    Queue-->>Controller: 返回 taskId
    Worker->>Snapshot: tryClaim
    Worker->>Agent: run(TaskRunContext)
    Agent->>Pipeline: handle(message, taskId)
    Pipeline->>AI: chat(systemPrompt, content)
    AI-->>Pipeline: AiChatResult
    Pipeline->>Draft: saveDraftAndNotify
    Draft->>Channel: 通知主人审批
    Worker->>Snapshot: SUSPENDED/AWAITING_APPROVAL
```

关键点：

- `WechatController` 不做长耗时 AI 调用。
- `TaskQueue` 先落库再推 Redis。
- `TaskWorker` 和 `TaskDispatcher` 都必须通过 `tryClaim` 领取任务。
- `SocialReplyPipeline` 生成的是草稿，不直接外发给联系人。
- `DraftService` 通知主人，等待 y/n/e 命令。

### 5.2 主人 y/n/e 到最终发送

```text
主人发送：y <draftId>
-> WechatController
-> OwnerCommandDetector 判定为主人命令
-> TaskQueue.submitImmediate(OWNER_COMMAND)
-> OwnerCommandAgentWorker
-> DraftService.handleOwnerCommand
-> MessageDeliveryService.send
-> WechatGatewayClient / 其他 MessageChannel
-> TaskSnapshotStore: RESUMED -> DONE
```

`n <draftId>` 会拒绝草稿并让任务失败。`e <draftId> <新内容>` 会使用新内容发送，并写入草稿处理状态。

### 5.3 Redis 快路和 PostgreSQL 恢复路

```mermaid
flowchart LR
    A[TaskQueue 写 task_snapshot] --> B[推 Redis 队列]
    B --> C[TaskWorker poll]
    C --> D[TaskSnapshotStore.tryClaim]
    A --> E[TaskDispatcher 定期扫描 READY]
    E --> D
    D --> F[执行 Agent]
    F --> G[TaskRunStore/TaskEventStore]
    F --> H[TaskSnapshotStore.updateStatus]
    I[RUNNING 租约过期] --> J[reclaimExpiredLeases]
    J --> E
```

关键点：

- Redis 快路负责低延迟唤醒。
- PostgreSQL 恢复路负责可靠性。
- `task_snapshot.status` 和 `lease_expires_at` 是恢复扫描关键字段。

### 5.4 记忆召回和上下文压缩

```text
IncomingMessage
-> LongTermMemoryService.recallBlocksForMessage
-> MemorySubjectResolver 解析联系人/主体
-> MemoryProfileProjector.buildRecallContext
-> MemoryRecallLogStore.record
-> ContextAssembler.assembleParts
-> ContextOptimizer.optimize
-> PersonaService.buildSocialSystemPrompt
-> AiRouterService.chat
```

关键点：

- 记忆召回会写 `memory_recall_log`。
- 上下文压缩保护当前用户消息和关键系统上下文。
- 长期记忆不会直接替代原始聊天记录，二者职责不同。

### 5.5 工具调用和审批

```text
McpController / Agent
-> HTTP 路径先校验 X-PersonaOS-Approval-Token（Java 内部调用不走 Controller）
-> McpToolService.callTool
-> ToolGuard.authorize
   -> ToolRiskPolicy.riskOf
   -> ApprovalPolicy.decide
-> ToolCallAuditStore.record
-> ALLOW: 调用 MCP transport
-> REQUIRE_APPROVAL: ToolApprovalService.requestApproval 写 pending_tool_call，并保存 audit_id
-> DENY: 返回 blocked
-> 主人 approve/reject: ToolApprovalService 回填 pending_tool_call 和 tool_call_audit.outcome
```

关键点：

- MCP 工具调用不能绕开 `ToolGuard`。
- 未登记工具默认风险更高。
- 需要审批的工具进入 `pending_tool_call`，不是直接失败。
- `pending_tool_call.audit_id` 必须指向原始 `tool_call_audit.id`，否则审批后的最终结果无法回填审计链。
- 启用 MCP 后，HTTP 管理入口 `/api/mcp/*` 必须设置 `personaos.mcp.approval-token`，请求时带 `X-PersonaOS-Approval-Token`；未配置或不匹配都会拒绝访问。

## 6. 包与类详解

说明：

- “方法”列列出显式业务方法、接口方法和静态工厂方法；Lombok 自动生成的 getter/setter 不逐个展开。
- “调用/使用方”表示主要调用关系，不表示所有编译级引用。
- 实体/Mapper 类的方法很多来自 MyBatis-Plus `BaseMapper` 或 Lombok，文档重点写它们被谁用、对应哪张表。

### 6.1 根包、annotation、infra、model

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `PersonaOsApplication` | Spring Boot 启动入口。 | `main` | 本地启动、测试上下文。 | 无 |
| `SecureCheck` | 标记需要安全切面检查的入口方法。 | 注解无业务方法 | `SecurityAspect` 读取；`WechatController` 使用。 | 无 |
| `JsonMapTypeHandler` | MyBatis JSONB 和 Java `Map` 的转换器。 | 类型处理器覆盖方法 | `TaskEvent`、长期记忆模型、JSONB 字段实体。 | JSONB 字段 |
| `IncomingMessage` | 系统内部统一入站消息模型。 | record/数据访问方法 | `MessageConverter` 创建；`SecurityFilter`、`CognitionEngine`、`SocialReplyPipeline`、记忆服务读取。 | `chat_message` 间接 |
| `WechatMessageDTO` | 微信入口 DTO。 | DTO 访问方法 | `WechatController` 接收；`MessageConverter` 转换。 | 无 |
| `MessageType` | 消息类型枚举。 | 枚举值 | `ChatMessage`、转换器、业务判断。 | `chat_message.message_type` |
| `SenderType` | 发送者类型枚举。 | 枚举值 | `ChatMessage`、`ChatMessageService`。 | `chat_message.sender_type` |
| `ChatMessage` | 聊天消息实体。 | `isFromUser`，Lombok 方法 | `ChatMessageMapper`、`ChatMessageService`、`ChatContextService`。 | `chat_message` |

### 6.2 wechat 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `WechatController` | 微信入站 HTTP 入口；做安全检查后把消息提交到任务队列。 | `health`、`receiveMessage` | 外部网关调用；内部依赖 `MessageConverter`、`OwnerCommandDetector`、`TaskQueue`。 | 写 `task_snapshot` 间接 |
| `MessageConverter` | 将 `WechatMessageDTO` 转成 `IncomingMessage`。 | `convert` | `WechatController` 调用。 | 无 |
| `WechatGatewayClient` | 微信出站通道，实现 `MessageChannel`。 | `channel`、`send`、`sendMessage` | `MessageDeliveryService` 调用；测试验证网关请求。 | `task_event` 可能记录发送结果 |
| `ChatMessageMapper` | `chat_message` 的 MyBatis Mapper。 | `BaseMapper` 方法 | `ChatMessageService`、`ChatContextService`。 | `chat_message` |
| `ChatMessageService` | 保存用户消息、AI 消息，查询最近消息。 | `saveUserMessage`、`saveAiMessage`、`findRecentMessages` | `SocialReplyPipeline`、历史上下文服务、测试。 | `chat_message` |
| `ChatContextService` | 从聊天表读取最近历史，用于短期上下文。 | `getRecentHistory` | 社交链路/旧链路上下文组装。 | `chat_message` |
| `ConversationContextManager` | Redis 会话上下文管理，负责短期上下文读写。 | `getContext`、`updateContext`、`updateField`、`updateLastMessage` | 微信/社交上下文辅助逻辑。 | Redis |

### 6.3 channel、telegram、feishu 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `MessageChannel` | 外发通道接口。 | `channel`、`send` | `MessageDeliveryService` 聚合所有实现。 | 无 |
| `MessageDeliveryService` | 根据 channel 路由外发消息，统一生成请求 ID。 | `send(OutboundMessageRequest)`、`send(String, String, String, String)`、`newRequestId` | `DraftService`、工具/内容后续外发逻辑。 | `task_event` 间接 |
| `OutboundMessageRequest` | 统一外发请求。 | `withDefaults` | `MessageDeliveryService`、各 `MessageChannel`。 | 无 |
| `OutboundMessageResult` | 统一外发结果。 | record 访问方法 | `MessageDeliveryService`、`DraftService`。 | 无 |
| `MessageChannelException` | 外发异常，携带通道、请求 ID、状态码、是否可重试。 | `channel`、`requestId`、`statusCode`、`retryable` | 通道实现抛出；`DraftService`/Worker 捕获。 | `task_event` 可记录失败 |
| `AbstractDisabledChannel` | 未启用通道的基类，给出明确失败。 | `send` | `TelegramMessageChannel`、`FeishuMessageChannel` 继承。 | 无 |
| `TelegramMessageChannel` | Telegram 通道骨架。 | `channel`、继承 `send` | `MessageDeliveryService` 可路由；当前多为禁用状态。 | 无 |
| `FeishuMessageChannel` | 飞书通道骨架。 | `channel`、继承 `send` | `MessageDeliveryService` 可路由；当前多为禁用状态。 | 无 |

### 6.4 security 和 security/tool 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `SecurityFilter` | 入站消息安全过滤：开关、长度、黑名单、白名单、群策略。 | `check`，`FilterResult.ok`、`FilterResult.reject` | `SecurityAspect`、`SocialReplyPipeline`。 | 无 |
| `SecurityAspect` | AOP 切面，拦截 `@SecureCheck` 入口。 | `doCheck` | `WechatController` 的注解触发。 | 无 |
| `RiskLevel` | 动作风险等级枚举。 | 枚举值 L0-L4 | `ToolRiskPolicy`、`ApprovalPolicy`、`ToolGuard`。 | `tool_call_audit.risk` |
| `ToolCallRequest` | 工具调用裁决请求。 | record 访问方法 | `ToolGuard`、`McpToolService`。 | `tool_call_audit`、`pending_tool_call` |
| `ToolRiskPolicy` | 根据工具名判断风险等级，未知工具默认风险较高。 | `riskOf` | `ToolGuard`。 | 无 |
| `ApprovalPolicy` | 根据风险等级判断放行、需审批或拒绝。 | `decide` | `ToolGuard`。 | 无 |
| `ToolDecision` | 工具裁决枚举。 | 枚举值 | `ApprovalPolicy`、`ToolAuthorization`、`tool_call_audit`。 | `tool_call_audit.decision` |
| `ToolAuthorization` | 工具授权结果。 | `allowed`、`needsApproval`、`denied` | `ToolGuard` 返回；`McpToolService` 解释。 | 无 |
| `ToolGuard` | 动作级安全总闸门，串联风险、审批策略和审计。 | `authorize` | `McpToolService`、未来执行 Agent。 | 写 `tool_call_audit` |
| `ToolCallAudit` | 工具调用审计实体。 | Lombok 方法 | `ToolCallAuditMapper`、`ToolCallAuditStore`。 | `tool_call_audit` |
| `ToolCallAuditMapper` | 工具审计 Mapper。 | `BaseMapper` 方法 | `ToolCallAuditStore`。 | `tool_call_audit` |
| `ToolCallAuditStore` | 写工具裁决与执行结果。 | `record`、`recordOutcome` | `ToolGuard`、`McpToolService`。 | `tool_call_audit` |

### 6.5 runtime 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `TaskTypes` | 任务类型常量。 | 常量 | `TaskQueue`、各 `AgentWorker`、测试。 | `task_snapshot.task_type` |
| `TaskStatus` | 任务生命周期状态枚举。 | 枚举值 | `TaskSnapshotStore`、`TaskWorker`、`DraftService`。 | `task_snapshot.status` |
| `TaskStep` | 任务业务步骤枚举。 | 枚举值 | `AgentRunResult`、状态机、查询接口。 | `task_snapshot.current_step` |
| `TaskTransitionPolicy` | 状态流转白名单。 | `assertAllowed` | `TaskSnapshotStore` 在所有状态写入前调用。 | `task_state_transition` 间接 |
| `TaskMessage` | Redis 队列消息体。 | getter/setter | `TaskQueue` 创建；`TaskWorker` 消费；`TaskDispatcher` 重建。 | Redis，`task_snapshot.payload` |
| `TaskQueue` | 任务创建与 Redis 推送入口。 | `submitSocialReply`、`submitImmediate`、`submitSystemTask`、`poll`、`requeue`、`toJson` | `WechatController`、定时任务、Worker。 | 写 `task_snapshot`，使用 Redis |
| `TaskQueue.SocialPayload` | 社交任务载荷。 | record 访问方法，兼容构造器 | `TaskQueue`、`SocialAgentWorker`。 | `task_snapshot.payload` |
| `TaskWorker` | Redis 快路任务执行器。 | `startConsuming`、`shutdown`、`runClaimed` | 应用启动、`TaskDispatcher`、测试。 | 写 `task_run`、`task_event`、`task_snapshot` |
| `TaskDispatcher` | PostgreSQL 恢复路扫描器，回收过期 lease 并领取 READY 任务。 | `start`、`stop` | 应用生命周期；调用 `TaskWorker.runClaimed`。 | 读写 `task_snapshot` |
| `TaskSnapshotStore` | 任务状态机唯一写入口。 | `save`、`load`、`listRecent`、`findAwaitingApprovalTasks`、`tryClaim`、`findClaimable`、`reclaimExpiredLeases`、`updateStatus`、`markReady`、`markBlocked`、`archive` | `TaskQueue`、`TaskWorker`、`TaskDispatcher`、`DraftService`、`TaskQueryService`。 | `task_snapshot`、`task_state_transition`、`task_event` |
| `TaskStateMapper` | `task_snapshot` Mapper，含原子 claim SQL。 | `tryClaim`、`findClaimable`、`findExpiredRunningTasks`、`reclaimExpiredLease` 等 | `TaskSnapshotStore`。 | `task_snapshot` |
| `TaskState` | 任务快照实体。 | Lombok 方法 | `TaskSnapshotStore`、查询接口。 | `task_snapshot` |
| `TaskStateTransition` | 状态流转实体。 | Lombok 方法 | `TaskSnapshotStore` 写入。 | `task_state_transition` |
| `TaskStateTransitionMapper` | 状态流转 Mapper。 | `BaseMapper` 方法 | `TaskSnapshotStore`。 | `task_state_transition` |
| `TaskRun` | 单次执行尝试实体。 | Lombok 方法 | `TaskRunStore`、`TaskQueryService`、`DreamInputCollector`。 | `task_run` |
| `TaskRunMapper` | `task_run` Mapper。 | `BaseMapper` 方法 | `TaskRunStore`、复盘读取。 | `task_run` |
| `TaskRunStore` | 记录每次任务执行尝试。 | `start`、`finish`、`listByTaskId` | `TaskWorker`、`TaskQueryService`。 | `task_run` |
| `TaskEvent` | 结构化任务事件实体。 | Lombok 方法 | `TaskEventStore`、查询接口、复盘。 | `task_event` |
| `TaskEventMapper` | `task_event` Mapper。 | `BaseMapper` 方法 | `TaskEventStore`、复盘读取。 | `task_event` |
| `TaskEventStore` | 写入和查询任务事件。 | `append`、`listByTaskId` | `TaskWorker`、`TaskSnapshotStore`、`DraftService`、`TaskQueryService`。 | `task_event` |
| `TaskQueryService` | 任务只读查询服务。 | `getTask`、`listRecentTasks`、`listRuns`、`listEvents` | `TaskQueryController`。 | `task_snapshot`、`task_run`、`task_event` |
| `TaskQueryController` | 任务查询 HTTP 接口。 | `getTask`、列表/运行/事件查询、异常处理、视图 record | 前端/控制台/测试调用。 | 只读运行时表 |
| `TaskNotFoundException` | 任务不存在异常。 | 构造器 | `TaskQueryService` 抛出，Controller 处理。 | 无 |
| `LongTaskEngine` | 当前未被生产主链路使用的遗留兼容入口；保留作旧长任务迁移参考，新代码优先走 `TaskQueue` + `AgentWorker`，本类执行前也必须经 `tryClaim`。 | `executeSocialReply`、`completeTask`、`failTask` | 目前无 Controller、定时任务或事件监听器调用入口；不要作为新功能入口。 | `task_snapshot` |

### 6.6 agent 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `AgentWorker` | Agent 执行接口，运行时只依赖这个抽象。 | `descriptor`、`agentName`、`supports`、`run` | `TaskWorker` 匹配和调用。 | `task_run.agent_name` |
| `AgentDescriptor` | Agent 元信息：名称、lane、支持任务类型、风险等。 | `supports` | 各 Agent 返回；`TaskWorker` 判断支持关系。 | 无 |
| `TaskRunContext` | Agent 执行上下文。 | `from` | `TaskWorker` 从 `TaskMessage` 创建。 | `task_snapshot.payload` 间接 |
| `AgentRunResult` | Agent 统一返回状态。 | `done`、`failed`、`suspended`、`awaitingApproval` | 各 Agent 返回；`TaskWorker` 转成任务状态。 | `task_snapshot` 间接 |
| `SocialAgentWorker` | 社交回复任务 Agent。 | `descriptor`、`run` | `TaskWorker` 调用；内部调用 `SocialMessageHandler`。 | `chat_message`、`draft_message` 等间接 |
| `OwnerCommandAgentWorker` | 主人 y/n/e 命令 Agent。 | `descriptor`、`run` | `TaskWorker` 调用；内部调用 `DraftService`。 | `draft_message`、`task_snapshot` |
| `ResearchAgentWorker` | 每日研究/复盘 Agent。 | `descriptor`、`run` | 定时任务入队后由 `TaskWorker` 调用。 | `research_report` |
| `ContentAgentWorker` | 内容生成 Agent；解析并归一化选题，最多 120 字符，只生成脚本。 | `descriptor`、`run` | 内容任务入队后由 `TaskWorker` 调用。 | `content_piece` |

### 6.7 social、cognition、approval、owner 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `SocialMessageHandler` | 社交处理薄壳：主人命令快速判断，普通消息交给 pipeline。 | `handle`，`HandleResult` 工厂方法 | `SocialAgentWorker` 调用。 | 间接 |
| `SocialReplyPipeline` | 社交回复深链路编排。 | `handle`，`Result` 工厂方法 | `SocialMessageHandler` 调用；串联安全、聊天、认知、记忆、上下文、AI、草稿。 | `chat_message`、`memory_*`、`draft_message` |
| `CognitionEngine` | 三阶段认知决策：硬规则、价值评分、程序记忆。 | `decide`，`Decision.isApproved/isRejected/isSuspended` | `SocialReplyPipeline`。 | `procedural_memory` 间接 |
| `DecisionContext` | 规则和价值评分的事实上下文。 | `isOwner`、`isFriend`、`isStranger`、`hasDecision`、`contentContains` | `CognitionEngine`、规则类、`ValueScoringService`。 | 无 |
| `ValueScoringService` | 可选 AI 价值评分。 | `score`，`ValueScore` record | `CognitionEngine`。 | 无 |
| `OwnerDirectApproveRule` | 主人消息直接通过规则。 | `priority`、`when`、`then` | `CognitionEngine` Easy Rules。 | 无 |
| `FinancialKeywordRule` | 金融关键词挂起规则。 | `priority`、`when`、`then` | `CognitionEngine`。 | 无 |
| `GroupMessageRule` | 群消息保守处理规则。 | `priority`、`when`、`then` | `CognitionEngine`。 | 无 |
| `DangerousOperationRule` | 危险操作挂起规则。 | `priority`、`when`、`then` | `CognitionEngine`。 | 无 |
| `DraftService` | 草稿保存、通知主人、处理 y/n/e、超时补偿。 | `saveDraftAndNotify`、`handleOwnerCommand`、`compensateExpiredDrafts`、`compensateExpiredDraftsOnSchedule`、`reportHealth` | `SocialReplyPipeline`、`OwnerCommandAgentWorker`、定时补偿。 | `draft_message`、Redis、`task_snapshot`、`task_event` |
| `OwnerCommandDetector` | 判断消息是否是主人审批命令。 | `isOwnerCommand` | `WechatController`、`SocialMessageHandler`。 | 无 |
| `DraftMessage` | 草稿审批实体。 | Lombok 方法 | `DraftMessageMapper`、`DraftService`、复盘。 | `draft_message` |
| `DraftMessageMapper` | 草稿 Mapper。 | `BaseMapper` 方法 | `DraftService`、`DreamInputCollector`。 | `draft_message` |
| `OwnerIdentityService` | 主人身份和默认通道管理。 | `defaultChannel`、`isOwner`、`normalizeChannel`、`ownerIdFor` | `OwnerCommandDetector`、`DraftService`、`SocialReplyPipeline`、记忆主体解析。 | 配置、`external_identity` 间接 |

### 6.8 persona、ai、context 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `PersonaService` | 构建人格 prompt。 | `buildNeutralSystemPrompt`、`buildSocialSystemPrompt` | `SocialReplyPipeline`、内容/研究中立 prompt 可用。 | 配置 |
| `EnvironmentProvider` | 提供日期、环境、天气/新闻等上下文。 | `getCurrentEnv` | `SocialReplyPipeline`。 | Redis/缓存间接 |
| `PersonaMaskController` | 查看可用人格 mask。 | `listMasks` | 控制台/前端。 | 配置 |
| `AiRequest` | AI 请求对象。 | `cloudChat` | `AiRouterService`、provider。 | 无 |
| `AiChatResult` | AI 回复结果。 | record 访问方法 | `AiRouterService` 返回给业务。 | 无 |
| `AiProvider` | AI provider 接口。 | `providerName`、`routeName`、`model`、`cloud`、`capabilities`、`supports`、`chat` | `AiRouterService` 聚合。 | 无 |
| `AiRouterService` | 多模型路由入口。 | `chat` | `SocialReplyPipeline`、`ValueScoringService`、`ContentPipelineService`。 | 无 |
| `ClaudeService` | Claude provider 适配。 | `providerName`、`routeName`、`model`、`cloud`、`capabilities`、`supports`、`chat` | `AiRouterService`。 | 外部 API |
| `DeepSeekService` | DeepSeek provider 适配。 | 同 provider 方法 | `AiRouterService`。 | 外部 API |
| `OllamaProvider` | 本地 Ollama provider。 | 同 provider 方法 | `AiRouterService`、本地模型配置。 | 本地 Ollama |
| `AiProviderController` | 查看 provider 列表。 | `listProviders` | 控制台/调试。 | 无 |
| `AiCapability` | AI 能力枚举。 | 枚举值 | `AiProvider` 能力声明。 | 无 |
| `PrivacyLevel` | 隐私等级枚举。 | 枚举值 | AI 路由策略。 | 无 |
| `QualityTier` | 质量等级枚举。 | 枚举值 | AI 路由策略。 | 无 |
| `ContextBlock` | 业务上下文块。 | record 访问方法 | `LongTermMemoryService` 输出；`ContextAssembler` 输入。 | 无 |
| `ContextPart` | 压缩器内部上下文片段。 | `of`、`withContent`、`asSummary`、`estimateTokens` | `ContextAssembler`、`ContextOptimizer`。 | 无 |
| `ContextAssembler` | 把记忆、历史、环境组装成上下文片段和 prompt。 | `assemble`、`assembleParts`、`renderParts`、`socialBlocks` | `SocialReplyPipeline`。 | `memory_*` 间接 |
| `ContextBudget` | token 预算和水位线。 | `defaults`、`targetTokens` | `ContextOptimizer`。 | 无 |
| `ContextOptimizer` | 上下文压缩主引擎。 | 构造器、`optimize` | `SocialReplyPipeline`。 | 替换缓存 |
| `OptimizedContext` | 压缩结果。 | record 访问方法 | `ContextOptimizer` 返回。 | 无 |
| `ContextReplacement` | 替换/摘要记录。 | record 访问方法 | `ContextOptimizer`。 | 缓存 |
| `ContextSummarizer` | 摘要接口。 | 接口方法 | `ContextOptimizer` 可注入。 | 无 |
| `ReplacementCacheStore` | 替换缓存接口。 | `get`、`put` | `ContextOptimizer`。 | 可替换存储 |
| `InMemoryReplacementCacheStore` | 内存替换缓存。 | `get`、`put` | 默认 `ContextOptimizer`。 | 内存 |
| `CompressionTier` | 压缩水位线枚举。 | 枚举值 | `ContextBudget`、`ContextOptimizer`。 | 无 |
| `Compressibility` | 片段可压缩能力枚举。 | 枚举值 | `ContextPart`、`ContextOptimizer`。 | 无 |
| `ContextPartKind` | 上下文片段类型枚举。 | 枚举值 | `ContextPart`。 | 无 |
| `ProtectionLevel` | 片段保护等级。 | 枚举值 | `ContextOptimizer`。 | 无 |
| `ReplacementType` | 替换类型枚举。 | 枚举值 | `ContextReplacement`。 | 无 |

### 6.9 memory 和 memory/longterm 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `ProceduralMemory` | 程序记忆实体，记录任务类型、执行路径、置信度。 | Lombok 方法 | `ProceduralMemoryMapper`、`ProceduralMemoryService`。 | `procedural_memory` |
| `ProceduralMemoryMapper` | 程序记忆 Mapper。 | `BaseMapper` 方法 | `ProceduralMemoryService`。 | `procedural_memory` |
| `ProceduralMemoryService` | 记录经验、查询最佳执行路径、打印统计。 | `record`、`findBestPath`、`printComplexTaskStats` | `CognitionEngine`、任务复盘。 | `procedural_memory` |
| `LongTermMemoryService` | 长期记忆写入与召回编排。 | `rememberUserMessage`、`buildContextForMessage`、`recallBlocksForMessage` | `SocialReplyPipeline`。 | `memory_item`、`memory_evidence`、`memory_profile`、`memory_recall_log` |
| `MemorySubjectResolver` | 把平台消息解析成稳定记忆主体。 | `resolve`、`scopeIdFor` | `LongTermMemoryService`、治理服务。 | `external_identity` |
| `ExplicitFactExtractor` | 规则提取显式事实。 | `extractFacts`、`normalizeText` | `LongTermMemoryService`。 | `memory_item` 间接 |
| `SensitiveMemoryFilter` | 敏感信息拦截和脱敏。 | `evaluate`、`redact`，`FilterDecision` | `LongTermMemoryService`。 | `memory_item` 内容安全 |
| `ContactProfileAnalyzer` | 联系人画像分析辅助。 | `analyze` | `MemoryProfileProjector` 或长期记忆链路。 | `memory_profile` |
| `MemoryProfileProjector` | 根据原子事实重建画像，并构造召回上下文。 | `rebuildProfile`、`buildContext`、`buildRecallContext`，`RecallContext` | `LongTermMemoryService`、治理接口。 | `memory_profile`、`memory_item` |
| `MemoryRecallLogStore` | 记录和查询召回审计。 | `record`、`list` | `LongTermMemoryService`、`MemoryGovernanceService`、复盘。 | `memory_recall_log` |
| `MemoryGovernanceService` | 记忆治理服务：列表、状态、身份映射、召回日志。 | `listItems`、`listEvidence`、`updateStatus`、`listProfiles`、`listRecallLogs`、`listIdentities`、`upsertIdentity`、`updateIdentityStatus` | `MemoryGovernanceController`。 | `memory_*`、`external_identity` |
| `MemoryGovernanceController` | 记忆治理 HTTP 接口；所有入口校验 `X-PersonaOS-Admin-Token`。 | 列表/更新/身份接口、异常处理、请求 record | 前端/控制台/测试。 | 只读/写长期记忆表 |
| `ProfessionalPersonalityClient` | 可选外部人格/画像分析客户端。 | `analyze` | 长期记忆画像增强。 | 外部 API/配置 |
| `MemoryEvolutionService` | 夜间记忆进化：在同 owner、主体、记忆类型、作用域内合并重复内容，并遗忘低价值旧记忆。 | `evolve`，`EvolutionResult` | `MemoryEvolutionJob`、测试。 | `memory_item` |
| `MemoryEvolutionJob` | 定时触发记忆进化。 | `runNightlyEvolution` | Spring Scheduler。 | `memory_item` |
| `MemoryNotFoundException` | 记忆不存在异常。 | 构造器 | `MemoryGovernanceService`。 | 无 |
| `MemoryItem` | 原子记忆实体。 | Lombok 方法 | `MemoryItemMapper`、长期记忆服务。 | `memory_item` |
| `MemoryEvidence` | 记忆证据实体。 | Lombok 方法 | `MemoryEvidenceMapper`、长期记忆服务。 | `memory_evidence` |
| `MemoryProfile` | 聚合画像实体。 | Lombok 方法 | `MemoryProfileMapper`、画像投影器。 | `memory_profile` |
| `MemoryRecallLog` | 召回审计实体。 | Lombok 方法 | `MemoryRecallLogMapper`、召回日志服务。 | `memory_recall_log` |
| `ExternalIdentity` | 平台身份到稳定主体的映射实体。 | Lombok 方法 | `ExternalIdentityMapper`、主体解析和治理服务。 | `external_identity` |
| `MemorySubject` | 记忆主体坐标。 | record 访问方法 | `MemorySubjectResolver`、画像和召回。 | 多表 owner/subject 字段 |
| `MemoryItemMapper` | 原子记忆 Mapper。 | `BaseMapper` 方法 | 长期记忆和治理服务。 | `memory_item` |
| `MemoryEvidenceMapper` | 证据 Mapper。 | `BaseMapper` 方法 | 长期记忆和治理服务。 | `memory_evidence` |
| `MemoryProfileMapper` | 画像 Mapper。 | `BaseMapper` 方法 | 画像投影器、治理服务。 | `memory_profile` |
| `MemoryRecallLogMapper` | 召回日志 Mapper。 | `BaseMapper` 方法 | `MemoryRecallLogStore`。 | `memory_recall_log` |
| `ExternalIdentityMapper` | 身份映射 Mapper。 | `BaseMapper` 方法 | `MemorySubjectResolver`、治理服务。 | `external_identity` |

### 6.10 dream、research、content 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `DreamInput` | 夜间复盘输入快照。 | record/数据访问方法 | `DreamInputCollector` 创建；`DreamEngine` 读取。 | 多张运行表 |
| `DreamInputCollector` | 聚合任务失败、草稿卡住、网关失败、召回日志等事实。 | `collect` | `DreamInsightService`、`DailyReviewService`。 | `task_run`、`task_event`、`draft_message`、`memory_recall_log` |
| `DreamEngine` | 确定性规则分析复盘输入，生成洞察候选。 | `analyze` | `DreamInsightService`。 | 无 |
| `DreamInsightService` | 夜间洞察编排、去重、审核状态更新。 | `runDream`、`runDreamForLastHours`、`list`、`approve`、`reject` | `NightlyDreamJob`、`DreamController`。 | `dream_insight` |
| `NightlyDreamJob` | 定时触发夜间复盘。 | 定时方法 | Spring Scheduler。 | `dream_insight` |
| `DreamController` | Dream 洞察 HTTP 接口；所有入口校验 `X-PersonaOS-Admin-Token`。 | `run`、`list`、`approve`、`reject`、`handleNotFound` | 控制台/测试。 | `dream_insight` |
| `DreamInsight` | 洞察实体。 | Lombok 方法 | `DreamInsightMapper`、服务和控制器。 | `dream_insight` |
| `DreamInsightMapper` | 洞察 Mapper。 | `BaseMapper` 方法 | `DreamInsightService`。 | `dream_insight` |
| `DreamInsightType` | 洞察类型枚举。 | 枚举值 | `DreamEngine`、实体。 | `dream_insight.insight_type` |
| `DreamReviewStatus` | 洞察审核状态枚举。 | 枚举值 | `DreamInsightService`。 | `dream_insight.review_status` |
| `DreamInsightNotFoundException` | 洞察不存在异常。 | 构造器 | `DreamInsightService`、Controller 异常处理。 | 无 |
| `DailyResearchJob` | 定时提交每日研究/复盘任务。 | `scheduleDailyReview` | Spring Scheduler、`TaskQueue`。 | `task_snapshot` |
| `DailyReviewService` | 生成系统内部每日复盘报告。 | `generate`、`latest`、`recent` | `ResearchAgentWorker`、`ResearchController`。 | `research_report` |
| `ResearchController` | 研究报告 HTTP 接口。 | `latest`、`recent` | 控制台/前端。 | `research_report` |
| `ResearchReport` | 研究报告实体。 | Lombok 方法 | `ResearchReportMapper`、服务。 | `research_report` |
| `ResearchReportMapper` | 研究报告 Mapper。 | `BaseMapper` 方法 | `DailyReviewService`。 | `research_report` |
| `ContentPipelineService` | 内容 Agent 选题到中立脚本的编排；不做人格化，不做视频合成或发布。 | `produce`、`latest`、`recent` | `ContentAgentWorker`、`ContentController`。 | `content_piece` |
| `ContentController` | 内容接口；校验 `X-PersonaOS-Admin-Token` 后，`produce` 归一化选题并入队，不直接调用 AI。 | `produce`、`latest`、`recent`，`ProduceRequest` | 前端/控制台/测试。 | `content_piece` |
| `ContentPiece` | 内容片段实体。 | Lombok 方法 | `ContentPieceMapper`、服务。 | `content_piece` |
| `ContentPieceMapper` | 内容片段 Mapper。 | `BaseMapper` 方法 | `ContentPipelineService`。 | `content_piece` |

### 6.11 mcp 和 rag 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `McpTool` | MCP 工具描述。 | record/数据访问方法 | `McpToolRegistry`、`McpController`。 | 无 |
| `McpToolResult` | MCP 调用结果。 | `ok`、`error`、`blocked`、`pendingApproval` | `McpToolService` 返回。 | `pending_tool_call` 间接 |
| `McpTransport` | MCP 传输接口。 | `serverName`、`enabled`、`listTools`、`callTool` | `McpToolRegistry`、`HttpJsonRpcMcpTransport`。 | 无 |
| `HttpJsonRpcMcpTransport` | HTTP JSON-RPC MCP 传输实现。 | `serverName`、`enabled`、`listTools`、`callTool` | `McpTransportProvider` 创建。 | 外部 MCP server |
| `McpTransportProvider` | 根据配置创建可用 MCP transport。 | `active` | `McpToolRegistry`。 | 配置 |
| `McpToolRegistry` | 聚合工具列表并按工具名定位 transport。 | `listTools`、`transportForTool` | `McpToolService`、Controller。 | 无 |
| `McpToolService` | MCP 工具发现与调用入口，强制通过 `ToolGuard`；需审批时把审计 ID 传给审批队列。 | `listTools`、`callTool` | `McpController`、未来 Agent。 | `tool_call_audit`、`pending_tool_call` |
| `PendingToolCall` | 待审批工具调用实体，保存 `auditId` 以便审批后回填原始工具审计。 | Lombok 方法 | `PendingToolCallMapper`、`ToolApprovalService`。 | `pending_tool_call` |
| `PendingToolCallMapper` | 待审批工具 Mapper。 | `BaseMapper` 方法 | `ToolApprovalService`。 | `pending_tool_call` |
| `ToolApprovalService` | 工具调用人工审批队列；批准/拒绝后同步更新 `tool_call_audit.outcome`。 | `requestApproval`、`approve`、`reject`、`listPending` | `McpToolService`、`McpController`。 | `pending_tool_call`、`tool_call_audit` |
| `McpController` | MCP HTTP 接口；启用后校验 `X-PersonaOS-Approval-Token`，保护工具发现、调用和审批入口。 | `tools`、`call`、`pending`、`approve`、`reject` | 控制台/调试。 | `pending_tool_call`、`tool_call_audit` |
| `EmbeddingProvider` | embedding provider 接口。 | `name`、`dimension`、`embed` | `EmbeddingService`。 | 无 |
| `EmbeddingService` | 选择和调用 embedding provider。 | `active`、`dimension`、`embed` | `RagService`。 | 无 |
| `PlaceholderEmbeddingProvider` | 占位 embedding，确定性但非语义。 | `name`、`dimension`、`embed` | 默认 RAG 测试/未启用环境。 | 无 |
| `OllamaEmbeddingProvider` | Ollama 语义 embedding。 | `name`、`dimension`、`embed` | `EmbeddingService`。 | 本地 Ollama |
| `RagDocument` | RAG 文档实体。 | Lombok 方法 | `RagDocumentMapper`、`RagService`。 | `rag_document` |
| `RagDocumentMapper` | RAG Mapper，含 pgvector SQL。 | `insertDocument`、搜索方法 | `RagService`。 | `rag_document` |
| `RagSearchResult` | RAG 搜索结果。 | record/数据访问方法 | `RagService`、`RagController`。 | 无 |
| `RagService` | RAG 入库和检索。 | `ingest`、`search`、`searchAsContextBlocks` | `RagController`、未来上下文召回。 | `rag_document` |
| `RagController` | RAG HTTP 接口；RAG 启用后还要校验 `X-PersonaOS-Admin-Token`。 | `ingest`、`search` | 控制台/调试。 | `rag_document` |

### 6.12 config 包

| 类 | 作用 | 主要方法 | 调用/使用方 | 关联数据 |
|---|---|---|---|---|
| `PersonaProperties` | 主配置集合：AI、人格、主人、通道、草稿 TTL 等。 | 配置 getter/setter | 多数服务注入。 | `application*.yml`、`config/*.yml` |
| `AdminProperties` | 后台管理令牌配置。 | 配置 getter/setter | `AdminHttpGuard`。 | `personaos.admin.token` |
| `RuntimeProperties` | Worker/Dispatcher 参数。 | 配置 getter/setter | `TaskWorker`、`TaskDispatcher`。 | 配置 |
| `SecurityProperties` | 入站安全配置。 | 配置 getter/setter | `SecurityFilter`。 | `security.yml` |
| `CognitionProperties` | 认知价值评分配置。 | 配置 getter/setter | `ValueScoringService`。 | 配置 |
| `MemoryProperties` | 记忆系统配置。 | 配置 getter/setter | 长期记忆相关服务。 | 配置 |
| `McpProperties` | MCP server、总开关和 HTTP 管理令牌配置。 | 配置 getter/setter | `McpTransportProvider`、`McpController`。 | 配置 |
| `RagProperties` | RAG 和 embedding 配置。 | 配置 getter/setter | `EmbeddingService`、`RagService`。 | 配置 |
| `ToolSecurityProperties` | 工具风险配置。 | 配置 getter/setter | `ToolRiskPolicy`、`ApprovalPolicy`。 | 配置 |
| `MybatisPlusConfig` | MyBatis-Plus 配置。 | `mybatisPlusInterceptor` | Spring 容器。 | 无 |
| `AdminHttpGuard` | 后台管理 HTTP 入口令牌校验器。 | `guard` | `ContentController`、`DreamController`、`MemoryGovernanceController`、`RagController`。 | `personaos.admin.token` |

## 7. 数据表详解

### 7.1 总览

当前 Flyway 自动迁移表：

| 表 | 迁移 | 主要实体/Mapper | 主要写入方 | 主要读取方 |
|---|---|---|---|---|
| `chat_message` | V1 | `ChatMessage` / `ChatMessageMapper` | `ChatMessageService` | `ChatContextService`、社交链路 |
| `procedural_memory` | V1 | `ProceduralMemory` / `ProceduralMemoryMapper` | `ProceduralMemoryService` | `CognitionEngine` |
| `task_snapshot` | V1、V6 | `TaskState` / `TaskStateMapper` | `TaskQueue`、`TaskSnapshotStore` | `TaskWorker`、`TaskDispatcher`、`TaskQueryService` |
| `task_state_transition` | V1 | `TaskStateTransition` / `TaskStateTransitionMapper` | `TaskSnapshotStore` | 审计/排障 |
| `task_run` | V2 | `TaskRun` / `TaskRunMapper` | `TaskRunStore` | `TaskQueryService`、`DreamInputCollector` |
| `task_event` | V2 | `TaskEvent` / `TaskEventMapper` | `TaskEventStore` | `TaskQueryService`、`DreamInputCollector` |
| `memory_item` | V3 | `MemoryItem` / `MemoryItemMapper` | `LongTermMemoryService` | `MemoryProfileProjector`、治理服务 |
| `memory_evidence` | V3 | `MemoryEvidence` / `MemoryEvidenceMapper` | `LongTermMemoryService` | 治理服务 |
| `memory_profile` | V3 | `MemoryProfile` / `MemoryProfileMapper` | `MemoryProfileProjector` | 长期记忆召回、治理服务 |
| `memory_recall_log` | V4 | `MemoryRecallLog` / `MemoryRecallLogMapper` | `MemoryRecallLogStore` | 治理服务、`DreamInputCollector` |
| `external_identity` | V4 | `ExternalIdentity` / `ExternalIdentityMapper` | `MemoryGovernanceService` | `MemorySubjectResolver` |
| `draft_message` | V5 | `DraftMessage` / `DraftMessageMapper` | `DraftService` | `DraftService`、`DreamInputCollector` |
| `research_report` | V7 | `ResearchReport` / `ResearchReportMapper` | `DailyReviewService` | `ResearchController` |
| `tool_call_audit` | V8 | `ToolCallAudit` / `ToolCallAuditMapper` | `ToolCallAuditStore` | 工具审计/控制台 |
| `dream_insight` | V9 | `DreamInsight` / `DreamInsightMapper` | `DreamInsightService` | `DreamController` |
| `pending_tool_call` | V10 | `PendingToolCall` / `PendingToolCallMapper` | `ToolApprovalService` | `McpController` |
| `content_piece` | V11 | `ContentPiece` / `ContentPieceMapper` | `ContentPipelineService` | `ContentController` |

可选手动表：

| 表 | 脚本 | 主要实体/Mapper | 说明 |
|---|---|---|---|
| `rag_document` | `src/main/resources/db/optional/rag_pgvector.sql` | `RagDocument` / `RagDocumentMapper` | 需要 PostgreSQL 安装 pgvector 后手动执行，不属于自动 Flyway。 |

### 7.2 `chat_message`

用途：保存原始聊天消息，是 M0 原始证据层的一部分。

关键字段：

| 字段 | 说明 |
|---|---|
| `id` | 主键。 |
| `conversation_id` | 会话 ID，通常是用户 ID 或群 ID。 |
| `from_id` | 发送者 ID。 |
| `sender_type` | 用户/AI/系统等发送者类型。 |
| `content` | 消息文本。 |
| `message_type` | 文本、图片等消息类型。 |
| `timestamp` | 外部消息时间戳。 |
| `received_at` | 系统接收时间。 |
| `context` | JSONB 上下文。 |
| `env` | JSONB 环境信息。 |
| `conversation_step` | 会话步骤计数。 |

谁用：

- 写入：`ChatMessageService.saveUserMessage`、`saveAiMessage`。
- 读取：`ChatMessageService.findRecentMessages`、`ChatContextService.getRecentHistory`。
- 间接影响：长期记忆提取和上下文组装。

读代码提示：

- 看它时重点关注“原始证据”和“短期历史”的区别。
- 如果你要调整最近聊天窗口，先看 `ChatMessageService` 和 `ChatContextService`。

### 7.3 `procedural_memory`

用途：记录任务类型对应的执行经验，属于 M5/SOP 的早期形态。

关键字段：

| 字段 | 说明 |
|---|---|
| `task_type` | 任务类型。 |
| `task_goal_summary` | 目标摘要。 |
| `execution_path` | JSONB 执行路径。 |
| `step_count` | 步数。 |
| `success` | 是否成功。 |
| `confidence_score` | 经验置信度。 |
| `duration_ms` | 耗时。 |
| `token_used` | token 消耗。 |

谁用：

- 写入：`ProceduralMemoryService.record`。
- 读取：`ProceduralMemoryService.findBestPath`，由 `CognitionEngine` 的经验检索阶段使用。

注意：

- 它不是长期用户记忆，而是“系统以后怎么做”的程序经验。
- 当前实现还比较轻，未来可能和 Skill/SOP 融合。

### 7.4 `task_snapshot`

用途：任务最新状态事实源，是运行时最核心的表。

关键字段：

| 字段 | 说明 |
|---|---|
| `task_id` | 任务主键。 |
| `task_type` | 任务类型，如 `SOCIAL_REPLY`、`OWNER_COMMAND`。 |
| `status` | 生命周期状态。 |
| `current_step` | 当前业务步骤。 |
| `from_id`、`from_name`、`content` | 入站消息冗余快照。 |
| `draft_id` | 等待审批时关联草稿。 |
| `error_message` | 最近错误或挂起原因。 |
| `payload` | V6 新增，任务执行载荷 JSON。 |
| `priority` | V6 新增，调度优先级。 |
| `scheduled_at` | V6 新增，计划执行时间。 |
| `retry_count` | V6 新增，失败重试次数；Dispatcher 从 DB 恢复任务时用它重建 `TaskMessage.retryCount`。 |
| `claimed_by` | V6 新增，当前租约持有者。 |
| `lease_expires_at` | V6 新增，租约过期时间。 |
| `last_heartbeat_at` | V6 新增，长任务心跳。 |

谁用：

- 创建：`TaskQueue`。
- 更新：`TaskSnapshotStore`。
- 领取：`TaskWorker` 和 `TaskDispatcher` 通过 `tryClaim`。
- 查询：`TaskQueryService`。
- 审批恢复：`DraftService`。

关键不变量：

- 不要绕过 `TaskSnapshotStore` 直接更新状态。
- `tryClaim` 必须是条件 UPDATE，避免多个 Worker 重复执行。
- Redis 丢消息时，Dispatcher 依赖这个表恢复任务。
- Redis 中的 `TaskMessage.retryCount` 不是可靠事实源，失败重投后要同步到 `task_snapshot.retry_count`，避免恢复后额外多重试。

### 7.5 `task_state_transition`

用途：记录任务状态流转历史。

关键字段：

| 字段 | 说明 |
|---|---|
| `task_id` | 任务 ID。 |
| `from_status` | 流转前状态，首次可为空。 |
| `to_status` | 流转后状态。 |
| `to_step` | 流转后的业务步骤。 |
| `reason` | 失败、挂起、重试或人工操作原因。 |
| `operator` | 操作者，当前多为 SYSTEM。 |

谁用：

- 写入：`TaskSnapshotStore`。
- 读取：审计、排障、未来复盘。

注意：

- 它不是当前状态表，不要用它查询任务当前状态。
- 它适合回答“任务为什么变成现在这样”。

### 7.6 `task_run`

用途：记录一次任务执行尝试。

关键字段：

| 字段 | 说明 |
|---|---|
| `run_id` | 单次运行 UUID。 |
| `task_id` | 所属任务。 |
| `agent_name` | 执行 Agent。 |
| `attempt` | 第几次尝试。 |
| `status` | 运行状态。 |
| `started_at`、`ended_at` | 开始和结束时间。 |
| `outcome` | SUCCESS/FAILED/SUSPENDED/REQUEUED 等结果。 |
| `summary` | 运行摘要。 |
| `error_message` | 错误信息。 |
| `metadata` | JSONB 运行元数据。 |

谁用：

- 写入：`TaskRunStore.start`、`finish`，由 `TaskWorker` 调用。
- 读取：`TaskQueryService.listRuns`、`DreamInputCollector`。

与 `task_event` 区别：

- `task_run` 是一次执行尝试的头尾记录。
- `task_event` 是执行过程中的多个事实事件。

### 7.7 `task_event`

用途：记录任务过程事件，是复盘和排障的重要数据源。

关键字段：

| 字段 | 说明 |
|---|---|
| `task_id` | 任务 ID。 |
| `run_id` | 对应执行尝试。 |
| `kind` | 事件类型。 |
| `payload` | JSONB 事件载荷。 |
| `operator` | 事件操作者。 |
| `created_at` | 事件时间。 |

谁用：

- 写入：`TaskEventStore.append`，由 `TaskWorker`、`TaskSnapshotStore`、`DraftService` 等调用。
- 读取：`TaskQueryService.listEvents`、`DreamInputCollector`。

典型事件：

- task running/done/failed。
- draft approved/rejected/expired。
- gateway send failed。
- 状态补偿。

### 7.8 `memory_item`

用途：长期记忆原子事实表。

关键字段：

| 字段 | 说明 |
|---|---|
| `owner_id` | 属于哪个主人。 |
| `subject_type` | 主体类型，如 OWNER/CONTACT/GROUP。 |
| `subject_id` | 稳定主体 ID。 |
| `memory_type` | 记忆类型，如 FACT/PROFILE_HINT。 |
| `scope_type`、`scope_id` | 作用域。 |
| `content` | 原子事实正文。 |
| `summary` | 摘要。 |
| `attributes_json` | 结构化属性。 |
| `importance_score` | 重要性。 |
| `confidence_score` | 置信度。 |
| `source_count` | 来源数量。 |
| `status` | ACTIVE/SUPERSEDED/DELETED 等。 |
| `valid_from`、`valid_to` | 有效时间。 |

谁用：

- 写入：`LongTermMemoryService.rememberUserMessage`。
- 读取：`MemoryProfileProjector`、`MemoryGovernanceService`。

注意：

- 不要把大段聊天原文直接塞进这里。
- 一条 `memory_item` 应该尽量表达一个原子事实。

### 7.9 `memory_evidence`

用途：长期记忆和来源证据的映射。

关键字段：

| 字段 | 说明 |
|---|---|
| `memory_id` | 对应 `memory_item`。 |
| `evidence_type` | 证据类型，如 CHAT_MESSAGE/TASK_EVENT。 |
| `evidence_id` | 证据 ID。 |
| `evidence_excerpt` | 证据摘要。 |

谁用：

- 写入：`LongTermMemoryService`。
- 读取：`MemoryGovernanceService.listEvidence`。

注意：

- 高层画像必须能追溯到事实，事实必须能追溯到证据。

### 7.10 `memory_profile`

用途：对某个主体的聚合画像。

关键字段：

| 字段 | 说明 |
|---|---|
| `owner_id` | 主人。 |
| `subject_type` | 主体类型。 |
| `subject_id` | 主体 ID。 |
| `profile_json` | 聚合画像 JSONB。 |
| `source_memory_ids` | 画像来源记忆 ID。 |
| `version` | 版本。 |
| `updated_at` | 更新时间。 |

谁用：

- 写入：`MemoryProfileProjector.rebuildProfile`。
- 读取：`MemoryProfileProjector.buildContext`、长期记忆召回、治理接口。

注意：

- 画像是可重建结果，不是唯一事实源。
- 事实源仍然是 `memory_item` 和 `memory_evidence`。

### 7.11 `memory_recall_log`

用途：记录某次回复召回了哪些长期记忆。

关键字段：

| 字段 | 说明 |
|---|---|
| `task_id` | 对应任务。 |
| `owner_id` | 主人。 |
| `subject_type`、`subject_id` | 召回主体。 |
| `channel`、`external_id` | 外部身份。 |
| `recalled_memory_ids` | 被选中的记忆 ID。 |
| `context_preview` | 注入上下文预览。 |
| `metadata_json` | 召回元数据。 |

谁用：

- 写入：`MemoryRecallLogStore.record`。
- 读取：`MemoryGovernanceService.listRecallLogs`、`DreamInputCollector`。

注意：

- 这是调试“为什么 AI 提到了某个偏好”的关键表。

### 7.12 `external_identity`

用途：把微信、Telegram、飞书等平台 ID 映射到稳定记忆主体。

关键字段：

| 字段 | 说明 |
|---|---|
| `owner_id` | 主人。 |
| `subject_type` | 主体类型。 |
| `subject_id` | 稳定主体 ID。 |
| `channel` | 平台。 |
| `external_id` | 平台用户 ID。 |
| `display_name` | 展示名。 |
| `status` | ACTIVE 等状态。 |

谁用：

- 写入：`MemoryGovernanceService.upsertIdentity`。
- 读取：`MemorySubjectResolver`、治理接口。

注意：

- 不要直接用微信 ID 当长期记忆主键。
- 多平台记忆归并靠这张表。

### 7.13 `draft_message`

用途：草稿审批持久化记录。Redis 只保存活动草稿短缓存。

关键字段：

| 字段 | 说明 |
|---|---|
| `draft_id` | 草稿 ID。 |
| `task_id` | 关联任务。 |
| `channel` | 发送通道。 |
| `to_id`、`to_name` | 目标联系人。 |
| `original_content` | 原始用户消息。 |
| `draft_content` | AI 草稿或主人编辑后内容。 |
| `status` | 草稿状态。 |
| `created_at`、`expires_at` | 创建和过期时间。 |
| `approved_at`、`handled_at` | 审批和处理时间。 |
| `execution_path` | 执行路径/路由信息。 |

谁用：

- 写入：`DraftService.saveDraftAndNotify`。
- 更新：`DraftService.handleOwnerCommand`、超时补偿。
- 读取：`DraftService`、`DreamInputCollector`。

注意：

- 任务等待审批时，`task_snapshot.draft_id` 应指向这里。
- 草稿超时后要补偿任务状态。

### 7.14 `research_report`

用途：每日研究/复盘报告。

关键字段：

| 字段 | 说明 |
|---|---|
| `report_date` | 被复盘日期。 |
| `window_from`、`window_to` | 时间窗口。 |
| `summary` | Markdown 报告正文。 |
| `failed_task_count` | 失败任务数量。 |
| `pending_draft_count` | 卡住草稿数量。 |
| `rejected_draft_count` | 被拒草稿数量。 |
| `gateway_failure_count` | 网关失败数量。 |
| `recall_count` | 记忆召回数量。 |

谁用：

- 写入：`DailyReviewService.generate`。
- 读取：`ResearchController.latest`、`recent`。

注意：

- 当前研究报告是内部运行事实日报，不是外部互联网研究。

### 7.15 `tool_call_audit`

用途：记录每次工具调用的风险裁决和结果。

关键字段：

| 字段 | 说明 |
|---|---|
| `tool_name` | 工具名。 |
| `task_id` | 任务 ID。 |
| `agent_name` | Agent 名称。 |
| `args_summary` | 参数摘要。 |
| `risk` | 风险等级。 |
| `decision` | ALLOW/REQUIRE_APPROVAL/DENY。 |
| `outcome` | 最终结果。 |

谁用：

- 写入：`ToolCallAuditStore.record`。
- 更新：`ToolCallAuditStore.recordOutcome`。
- 触发：`ToolGuard.authorize`、`McpToolService.callTool`。

注意：

- 它是动作级安全审计，不是消息安全审计。
- 普通放行工具会记录 `SUCCESS`/`FAILED`/`NOT_FOUND`/`DENIED`。
- 审批工具会先记录 `PENDING_APPROVAL`，再由 `ToolApprovalService` 回填 `APPROVED_EXECUTED`、`APPROVED_FAILED`、`APPROVED_TOOL_NOT_FOUND` 或 `REJECTED_BY_OWNER`。

### 7.16 `dream_insight`

用途：夜间复盘生成的待审核洞察。

关键字段：

| 字段 | 说明 |
|---|---|
| `insight_type` | 洞察类型。 |
| `source_refs` | 来源引用 JSONB。 |
| `summary` | 洞察摘要。 |
| `proposed_action` | 建议动作 JSONB。 |
| `confidence` | 置信度。 |
| `review_status` | PENDING_REVIEW/APPROVED/REJECTED。 |
| `reviewed_at` | 审核时间。 |

谁用：

- 写入：`DreamInsightService.runDream`。
- 读取/审核：`DreamController`。

注意：

- Dream 机制只生成候选，不自动执行建议。

### 7.17 `pending_tool_call`

用途：工具调用人工审批队列。

关键字段：

| 字段 | 说明 |
|---|---|
| `tool_name` | 工具名。 |
| `arguments` | 参数。 |
| `task_id` | 任务 ID。 |
| `agent_name` | Agent。 |
| `risk` | 风险。 |
| `audit_id` | 关联 `tool_call_audit.id`，用于批准/拒绝后回填原始审计。 |
| `status` | PENDING/APPROVED/REJECTED/EXECUTED/FAILED。 |
| `result_content` | 执行结果。 |
| `decided_at` | 决策时间。 |

谁用：

- 写入：`ToolApprovalService.requestApproval`。
- 更新：`approve`、`reject`。
- 查询：`listPending`、`McpController.pending`。

注意：

- 这张表对应工具审批，不对应社交草稿审批。社交草稿用 `draft_message`。
- 不要把 `audit_id` 留空作为常态；为空时审批记录仍可处理，但动作级审计会断链。

### 7.18 `content_piece`

用途：内容 Agent 产出的内容片段。当前只表示脚本生成结果，不表示视频已合成或外部平台已发布。

关键字段：

| 字段 | 说明 |
|---|---|
| `topic` | 选题。 |
| `script` | 生成脚本。 |
| `status` | SCRIPT_READY/PENDING_VIDEO/PENDING_PUBLISH/PUBLISHED/FAILED。 |
| `platform` | 目标平台。 |
| `route` | AI 路由。 |

谁用：

- 写入：`ContentPipelineService.produce`。
- 读取：`latest`、`recent`、`ContentController`。

注意：

- 当前只落地脚本生成，正常状态是 `SCRIPT_READY`。
- `ContentController.produce` 会把空选题归一为“今日热点”，并把过长选题裁剪到 120 字符后再入队。
- 视频合成和发布应该走 MCP/工具审批，不应直接在这个服务里硬写外部发布逻辑。

### 7.19 `rag_document`（可选）

用途：RAG 知识片段和 pgvector 向量。

关键字段：

| 字段 | 说明 |
|---|---|
| `content` | 知识片段正文。 |
| `source_type` | 来源类型。 |
| `source_id` | 来源 ID。 |
| `embedding` | `vector(768)`。 |
| `created_at` | 创建时间。 |

谁用：

- 写入：`RagService.ingest`。
- 读取：`RagService.search`、`searchAsContextBlocks`。

注意：

- 它不在自动 Flyway 路径。
- 启用前必须安装 pgvector 并手动执行 `src/main/resources/db/optional/rag_pgvector.sql`。
- `personaos.rag.embedding.dimension` 必须和 `vector(768)` 一致，除非你同步改表结构。

## 8. 表到业务链路的反查

### 8.1 我看到 `task_snapshot` 有任务卡住了

按这个顺序查：

1. 查 `task_snapshot.status` 和 `current_step`。
2. 如果是 `READY`，看 `scheduled_at` 和 `priority`，再看 `TaskDispatcher` 是否启动。
3. 如果是 `RUNNING`，看 `claimed_by`、`lease_expires_at`、`last_heartbeat_at`。
4. 查 `task_run` 看最近一次 attempt。
5. 查 `task_event` 看最后一个事件。
6. 如果有 `draft_id`，查 `draft_message`。

对应代码：

- `TaskSnapshotStore.load`
- `TaskQueryService.getTask`
- `TaskQueryController`
- `TaskDispatcher.reclaimExpiredLeases`

### 8.2 我看到草稿没有发出去

按这个顺序查：

1. 查 `draft_message.status`。
2. 查 `draft_message.expires_at` 是否过期。
3. 查 `task_snapshot.draft_id` 是否指向这条草稿。
4. 查 `task_event` 是否有 gateway 失败事件。
5. 查通道配置和 `MessageDeliveryService`。

对应代码：

- `DraftService.handleOwnerCommand`
- `DraftService.compensateExpiredDrafts`
- `MessageDeliveryService.send`
- `WechatGatewayClient.send`

### 8.3 我看到 AI 回复使用了错误偏好

按这个顺序查：

1. 查 `memory_recall_log`，确认当时召回了哪些 `memory_item`。
2. 查这些 `memory_item.status`、`content`、`confidence_score`。
3. 查 `memory_evidence`，确认事实来源。
4. 查 `memory_profile.profile_json`，确认画像是否被旧事实污染。
5. 看 `ContextAssembler` 和 `ContextOptimizer` 是否把该记忆注入 prompt。

对应代码：

- `LongTermMemoryService.recallBlocksForMessage`
- `MemoryRecallLogStore.record`
- `MemoryProfileProjector.buildRecallContext`
- `ContextAssembler.socialBlocks`

### 8.4 我看到工具调用被挡住

按这个顺序查：

1. 查 `tool_call_audit.decision`。
2. 如果是 `DENY`，看 `risk` 是否 L4 或策略配置。
3. 如果是 `REQUIRE_APPROVAL`，查 `pending_tool_call.status`。
4. 查 `pending_tool_call.audit_id` 是否能对应到原始 `tool_call_audit.id`。
5. 如果批准后失败，看 `result_content`、`tool_call_audit.outcome` 和 MCP transport 错误。
6. 如果 HTTP 接口返回 403/503，先查 `personaos.mcp.approval-token` 和请求头 `X-PersonaOS-Approval-Token`。

对应代码：

- `ToolRiskPolicy.riskOf`
- `ApprovalPolicy.decide`
- `ToolGuard.authorize`
- `McpToolService.callTool`
- `ToolApprovalService.approve`

### 8.5 我看到复盘没有洞察

按这个顺序查：

1. 查 `task_run` 是否有失败/挂起记录。
2. 查 `task_event` 是否有网关失败事件。
3. 查 `draft_message` 是否有卡住/拒绝记录。
4. 查 `memory_recall_log` 是否有召回数据。
5. 手动调用 `DreamController.run` 或看 `NightlyDreamJob` 调度。

对应代码：

- `DreamInputCollector.collect`
- `DreamEngine.analyze`
- `DreamInsightService.runDream`

## 9. 测试应该怎么看

测试不要按目录顺序随便点。按风险顺序看：

| 顺序 | 测试 | 你要看什么 |
|---:|---|---|
| 1 | `TaskSnapshotStoreTest` | 状态写入、非法流转、claim 行为。 |
| 2 | `TaskWorkerTest` | Worker 如何执行、重试、挂起、失败。 |
| 3 | `TaskDispatcherTest` | DB 恢复路是否能领取 READY、回收 RUNNING。 |
| 4 | `TaskQueueTest` | 入队是否先落库、payload 是否保存。 |
| 5 | `PipelineIntegrationTest` | 从微信入口到任务/草稿的大链路。 |
| 6 | `SocialMessageHandlerTest` | 社交薄壳和 pipeline 分工。 |
| 7 | `DraftServiceTest` | y/n/e、草稿状态、超时补偿。 |
| 8 | `CognitionEngineTest`、`ValueScoringServiceTest` | 认知规则和价值评分。 |
| 9 | `ContextAssemblerTest`、`ContextOptimizerTest` | 上下文拼装和压缩预算。 |
| 10 | `LongTermMemoryServiceTest`、`MemoryProfileProjectorTest` | 长期记忆写入、画像、召回。 |
| 11 | `ToolGuardTest`、`McpToolServiceTest`、`ToolApprovalServiceTest` | 工具风险、MCP 调用和审批。 |
| 12 | `DreamEngineTest`、`DreamInsightServiceTest` | 夜间复盘规则和落库。 |
| 13 | `ContentPipelineServiceTest` | 内容脚本生成链路。 |

建议运行：

```bash
mvn test
```

如果只改某一块，先跑对应测试；涉及共享契约、运行时、安全、审批或跨模块行为时再扩大到全量测试。例如改运行时：

```bash
mvn test -Dtest=TaskSnapshotStoreTest,TaskWorkerTest,TaskDispatcherTest,TaskQueueTest
```

## 10. 常见修改任务的阅读路线

### 10.1 我要新增一个 Agent

阅读顺序：

1. `AgentWorker`
2. `AgentDescriptor`
3. `TaskTypes`
4. `ContentAgentWorker` 或 `ResearchAgentWorker`
5. `TaskQueue.submitSystemTask`
6. `TaskWorker` 的 Agent 匹配逻辑

实现原则：

- 新 Agent 实现 `AgentWorker`。
- 新任务类型加到 `TaskTypes`。
- 尽量不要改 `TaskWorker` 的核心执行流程。
- 返回 `AgentRunResult`，让 Worker 统一处理状态。

### 10.2 我要改社交回复效果

阅读顺序：

1. `SocialReplyPipeline`
2. `CognitionEngine`
3. `LongTermMemoryService`
4. `ContextAssembler`
5. `ContextOptimizer`
6. `PersonaService`
7. `AiRouterService`
8. `DraftService`

判断点：

- 是安全过滤导致没有生成？
- 是认知规则挂起？
- 是记忆召回内容不对？
- 是上下文压缩丢了关键内容？
- 是 prompt 风格问题？
- 是 provider 路由问题？

### 10.3 我要改任务可靠性

阅读顺序：

1. `TaskSnapshotStore`
2. `TaskStateMapper`
3. `TaskTransitionPolicy`
4. `TaskWorker`
5. `TaskDispatcher`
6. V6 迁移脚本

必须遵守：

- 状态写入只走 `TaskSnapshotStore`。
- claim 必须是数据库原子操作。
- Redis 不能成为唯一事实源。
- 修改状态枚举时同步检查迁移注释、测试和前端展示。

### 10.4 我要改审批

社交草稿审批阅读：

1. `DraftService`
2. `OwnerCommandDetector`
3. `OwnerCommandAgentWorker`
4. `MessageDeliveryService`
5. `draft_message` 表

工具审批阅读：

1. `ToolGuard`
2. `ApprovalPolicy`
3. `ToolApprovalService`
4. `McpToolService`
5. `pending_tool_call` 表

注意：

- 这两种审批不要混在一起。
- 社交草稿审批处理的是“是否发送这句话”。
- 工具审批处理的是“是否允许执行这个动作”。

### 10.5 我要改长期记忆

阅读顺序：

1. `LongTermMemoryService`
2. `MemorySubjectResolver`
3. `ExplicitFactExtractor`
4. `SensitiveMemoryFilter`
5. `MemoryProfileProjector`
6. `MemoryRecallLogStore`
7. `MemoryGovernanceService`
8. V3、V4 迁移脚本

必须遵守：

- 记忆要按 `owner_id + subject_type + subject_id` 隔离。
- 事实要能追溯证据。
- 敏感信息不要直接进入长期记忆。
- 画像是派生结果，可以重建。

### 10.6 我要改 MCP / 工具

阅读顺序：

1. `McpProperties`
2. `McpTransportProvider`
3. `McpToolRegistry`
4. `McpToolService`
5. `ToolGuard`
6. `ToolApprovalService`
7. `McpController`
8. `tool_call_audit` 和 `pending_tool_call`

必须遵守：

- 所有工具调用先过 `ToolGuard`。
- 未知工具默认不要轻易放行。
- 写操作和外部影响操作必须支持审批。
- 工具调用必须有审计。
- 需要审批的工具必须保留 `audit_id`，否则批准/拒绝后的最终结果无法串回原审计。
- HTTP 调试/管理入口必须带 `X-PersonaOS-Approval-Token`，不要让工具调用和审批接口裸露。

### 10.7 我要改 RAG

阅读顺序：

1. `RagProperties`
2. `EmbeddingProvider`
3. `EmbeddingService`
4. `RagDocumentMapper`
5. `RagService`
6. `src/main/resources/db/optional/rag_pgvector.sql`

必须确认：

- 数据库安装了 pgvector。
- 手动执行了可选 SQL。
- embedding 维度和 `vector(768)` 一致。
- RAG 没启用时接口要清晰失败，而不是启动失败。

## 11. 当前结构的边界和注意事项

### 11.1 当前代码处在快速演进期

工作区里有大量新增、修改、未跟踪文件。读代码时要以当前文件为准，不要只看旧文档。特别是旧架构文档里可能还写着 `MessageHandler` 或旧 `handler` 包，但当前主链路已经迁到：

```text
SocialAgentWorker -> SocialMessageHandler -> SocialReplyPipeline
```

如果文档和代码冲突，优先以当前代码和迁移脚本为准。

### 11.2 `src/main/sql` 里的旧 SQL 要谨慎看

当前自动迁移以 `src/main/resources/db/migration` 为准。`src/main/sql` 里有早期手工脚本，可能和 Flyway 迁移重复或漂移。新环境启动时真正执行的是 V1-V11。

判断表是否自动存在：

- 在 `src/main/resources/db/migration` 里：自动 Flyway。
- 在 `src/main/resources/db/optional` 里：手动可选。
- 只在 `src/main/sql` 里：遗留参考，不能当作自动事实。

### 11.3 Controller 不应该承载复杂业务

当前较好的边界是：

- Controller：参数、鉴权/安全注解、调用服务、返回 HTTP。
- Service/Pipeline：业务编排。
- Store/Mapper：数据库访问。
- Worker/Dispatcher：任务执行和恢复。

如果你看到 Controller 里开始拼 prompt、改状态、写多张表，就应该考虑下沉到服务。

### 11.4 Store 和 Service 的区别

当前代码里 `Store` 多用于“对运行事实的持久化封装”，例如：

- `TaskSnapshotStore`
- `TaskRunStore`
- `TaskEventStore`
- `ToolCallAuditStore`
- `MemoryRecallLogStore`

`Service` 多用于业务编排或领域逻辑，例如：

- `DraftService`
- `LongTermMemoryService`
- `DailyReviewService`
- `ContentPipelineService`

这个命名有助于你判断代码应该放在哪里。

### 11.5 任务状态不能散写

不要在业务服务里直接调用 Mapper 改 `task_snapshot.status`。原因：

- 会绕开 `TaskTransitionPolicy`。
- 会漏写 `task_state_transition`。
- 会漏写事件。
- 会破坏 Dispatcher 恢复逻辑。

正确做法是调用 `TaskSnapshotStore`。

### 11.6 AI 调用不能散写

业务代码不要直接 new 某个 provider，也不要绕过 `AiRouterService`。原因：

- 路由、fallback、隐私等级、模型能力都会被绕开。
- 后续切模型会变得困难。

正确做法：

```text
业务服务 -> AiRouterService -> AiProvider
```

### 11.7 外发不能散写

业务代码不要直接调用 `WechatGatewayClient`，除非你就在微信通道实现内部。原因：

- 多平台路由会被绕开。
- 请求 ID、异常处理、重试策略不统一。

正确做法：

```text
业务服务 -> MessageDeliveryService -> MessageChannel
```

### 11.8 工具执行不能散写

任何 MCP 或外部工具执行都不应绕过：

```text
ToolGuard -> ToolCallAuditStore / ToolApprovalService
```

否则系统会失去动作级审计和审批边界。

## 12. 建议的日常读代码方法

### 12.1 每次只追一条链路

不要同时追“消息、记忆、RAG、MCP、复盘”。每次选一条链路：

- 入站链路。
- 调度链路。
- 社交回复链路。
- 审批链路。
- 记忆链路。
- 工具链路。
- 复盘链路。

每条链路都按“入口 -> 编排 -> 存储 -> 测试”的顺序看。

### 12.2 看一个类时固定问 6 个问题

1. 它属于哪一层：入口、运行时、Agent、领域服务、存储、配置、模型？
2. 它由谁创建：Spring 注入、Mapper、手动 new、record？
3. 它由谁调用：Controller、Worker、Service、定时任务？
4. 它写哪些表或缓存？
5. 它读哪些表或配置？
6. 它的失败会让任务进入什么状态？

这 6 个问题能防止你陷在方法细节里。

### 12.3 看一个表时固定问 6 个问题

1. 这张表是事实源、审计表、派生表，还是缓存的持久备份？
2. 哪个迁移创建它？
3. 哪个实体和 Mapper 对应它？
4. 谁写入它？
5. 谁读取它？
6. 它在排障时回答什么问题？

例如：

- `task_snapshot` 回答“任务现在在哪”。
- `task_state_transition` 回答“任务怎么到这里的”。
- `task_run` 回答“谁执行过它”。
- `task_event` 回答“执行过程中发生了什么”。
- `draft_message` 回答“草稿审批到哪一步了”。
- `memory_recall_log` 回答“当时召回了哪些记忆”。

### 12.4 为行为改动匹配测试

行为改动应先定位相关测试：

```bash
rg -n "ClassName|methodName" src/test/java
```

如果现有覆盖不足，新增有意义的回归测试。运行时、审批、记忆、工具安全属于高风险模块，不能只靠手动检查；文档或机械改动不需要为了形式新增测试。

### 12.5 可选的每日阅读练习

如果你想把这套代码真正读熟，可以按 5 天节奏：

| 天数 | 主题 | 文件 |
|---:|---|---|
| 第 1 天 | 入站和任务 | `WechatController`、`TaskQueue`、`TaskWorker` |
| 第 2 天 | 状态机和恢复 | `TaskSnapshotStore`、`TaskDispatcher`、`TaskTransitionPolicy` |
| 第 3 天 | 社交和审批 | `SocialReplyPipeline`、`DraftService`、`MessageDeliveryService` |
| 第 4 天 | 记忆和上下文 | `LongTermMemoryService`、`ContextAssembler`、`ContextOptimizer` |
| 第 5 天 | 工具和复盘 | `ToolGuard`、`McpToolService`、`DreamInsightService`、`DailyReviewService` |

这是一套熟悉系统的学习路线，不是开发任务的前置门禁。

## 附录 A：包职责速查

| 包 | 职责 |
|---|---|
| `wechat` | 微信入站、出站和聊天存储。 |
| `channel` | 多平台外发通道抽象。 |
| `telegram`、`feishu` | 未来通道骨架。 |
| `security` | 入站消息安全。 |
| `security.tool` | 动作级工具安全。 |
| `runtime` | 任务队列、状态机、可恢复执行、审计查询。 |
| `agent` | Agent 抽象和具体 Worker。 |
| `social` | 社交回复编排。 |
| `cognition` | 规则、价值评分、经验检索。 |
| `approval` | 草稿审批。 |
| `owner` | 主人身份。 |
| `persona` | 人格和环境 prompt。 |
| `ai` | AI provider 和路由。 |
| `context` | 上下文组装和压缩。 |
| `memory` | 程序记忆。 |
| `memory.longterm` | 长期记忆、画像、身份映射、召回审计。 |
| `dream` | 夜间复盘洞察。 |
| `research` | 每日内部运行报告。 |
| `content` | 内容脚本生成。 |
| `mcp` | MCP 工具发现、调用、审批入口。 |
| `rag` | pgvector RAG。 |
| `config` | 配置绑定。 |
| `infra` | 基础设施类型处理器。 |
| `model` | 通用 DTO、POJO、枚举。 |

## 附录 B：最重要的系统不变量

1. Redis 不是事实源，PostgreSQL 才是事实源。
2. 任务状态写入只走 `TaskSnapshotStore`。
3. 任务领取只走原子 `tryClaim`。
4. 外发只走 `MessageDeliveryService`。
5. AI 调用只走 `AiRouterService`。
6. 工具调用必须先走 `ToolGuard`。
7. 社交人格只属于社交链路。
8. 长期记忆必须能追溯证据。
9. 草稿审批和工具审批是两套机制，不要混用。
10. Dream 洞察只生成建议，不自动执行。
