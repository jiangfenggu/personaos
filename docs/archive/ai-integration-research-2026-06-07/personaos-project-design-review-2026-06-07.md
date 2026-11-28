# PersonaOS 项目设计审查与完善建议

日期：2026-06-07
范围：`C:\projects\personaos` 当前源码、docs、Flyway 迁移、测试。
验证：已执行 `mvn test`，结果为 62 tests, 0 failures, 0 errors。

## 结论摘要

PersonaOS 的方向是对的：项目已经从“微信回复脚本”走向“有运行时、有审计、有通道抽象、有 Agent seam、有长期记忆”的后端内核。当前最大问题不是代码完全不能用，而是几个核心 seam 还不够深：运行时仍依赖 Redis pop，Agent 接口只表达执行，不表达能力和风险，AI 路由仍是字符串分支，记忆和上下文注入还没有统一预算，安全体系还停留在消息过滤，尚未覆盖 MCP/工具调用。

如果继续叠加多 Agent、RAG、本地模型和 MCP，这些浅 seam 会被放大。建议先加深 runtime、agent、AI provider、context、tool policy 五个 seam，再接大能力。

## 已做得比较好的地方

1. `AgentWorker` 和 `SocialAgentWorker` 已经把社交任务从 `TaskWorker` 中拆出，这是多 Agent 的正确前置。
2. `TaskRun` 和 `TaskEvent` 已经建立运行审计基础，后续做控制台、复盘、失败学习有事实源。
3. `MessageChannel` 和 `MessageDeliveryService` 已经把平台发送逻辑抽出来，避免微信逻辑继续污染审批和 worker。
4. 长期记忆已经拆出 `ExplicitFactExtractor`、`MemorySubjectResolver`、`MemoryProfileProjector`、`SensitiveMemoryFilter`，比一个巨型 `LongTermMemoryService` 更容易测试。
5. 当前测试数量不错，`mvn test` 通过，说明最近改动有基本回归保护。

## P0-1：任务运行时仍不是可恢复调度器

涉及文件：

- `src/main/java/com/personaos/runtime/TaskWorker.java:46`
- `src/main/java/com/personaos/runtime/TaskWorker.java:51`
- `src/main/java/com/personaos/runtime/TaskWorker.java:55`
- `src/main/java/com/personaos/runtime/TaskQueue.java:121`
- `src/main/java/com/personaos/runtime/TaskQueue.java:139`
- `src/main/java/com/personaos/runtime/TaskQueue.java:142`

### 问题

`TaskWorker` 在 `@PostConstruct` 中启动守护线程，线程池固定为 `Executors.newFixedThreadPool(3)`。`TaskQueue` 仍通过 Redis `leftPop` 取任务，PostgreSQL 只是保存 snapshot。文档里已经说 Redis 未来只是 wakeup signal，但当前代码还没有真正的 DB claim/lease 机制。

最危险的场景：

1. 任务已经写入 PostgreSQL 并 `markReady`。
2. Redis 队列消息被 `leftPop` 拿走。
3. 进程在执行前、执行中或标记完成前崩溃。
4. DB 中任务可能停在 `READY` 或 `RUNNING`，但没有 dispatcher 扫描和 lease 回收。

当前测试能覆盖 happy path，但不能证明运行时可恢复。

### 建议

新增 `TaskDispatcher`，让 PostgreSQL 成为真正的任务领取源：

1. `task_snapshot` 增加 `claimed_by`、`lease_expires_at`、`current_run_id`、`last_heartbeat_at`、`priority`、`scheduled_at`。
2. Dispatcher 周期扫描 `READY` 且 lease 可领取的任务。
3. 使用 SQL 条件更新原子 claim，避免多 worker 抢同一任务。
4. Redis 只负责 publish/wakeup，不保存任务事实。
5. `TaskWorker` 改成只执行 dispatcher 交来的 task，不自己 poll Redis。
6. 增加 lease 超时回收：`RUNNING` 超时回 `READY` 或 `BLOCKED`。

### 验证

1. 单测：两个 dispatcher 并发 claim 同一任务，只能成功一个。
2. 集成测试：模拟任务被 claim 后 worker 崩溃，lease 到期后可重新领取。
3. 集成测试：Redis 清空后，DB 中 `READY` 任务仍可被调度。

## P0-2：Agent seam 偏浅，无法承载多 Agent 自动化

涉及文件：

- `src/main/java/com/personaos/agent/AgentWorker.java:10`
- `src/main/java/com/personaos/agent/AgentWorker.java:17`
- `src/main/java/com/personaos/agent/AgentWorker.java:25`
- `src/main/java/com/personaos/agent/AgentWorker.java:34`
- `src/main/java/com/personaos/runtime/TaskWorker.java:128`
- `src/main/java/com/personaos/runtime/TaskWorker.java:139`

### 问题

`AgentWorker` 当前只有 `agentName()`、`supports()`、`run()`。这对第一个 `SocialAgentWorker` 足够，但对 Research、Content、Execution、RAG、MCP agent 不够。

缺少的信息包括：

1. Agent lane。
2. 支持的 task type。
3. 默认风险等级。
4. 是否需要审批。
5. 最大并发。
6. 资源锁策略。
7. 依赖哪些工具或模型。
8. 是否允许外部 side effect。

同时，`TaskWorker` 仍把 `OWNER_COMMAND` 作为内置特殊分支处理。这说明 seam 还没有彻底把“调度”和“业务执行”分开。

### 建议

新增 `AgentDescriptor`，让每个 agent 声明能力：

```java
public record AgentDescriptor(
    String name,
    String lane,
    Set<String> supportedTaskTypes,
    int maxConcurrency,
    RiskLevel defaultRisk,
    boolean requiresApprovalByDefault,
    Set<String> resourceLockTypes
) {}
```

`AgentWorker` 改为：

```java
AgentDescriptor descriptor();
AgentRunResult run(TaskRunContext context) throws Exception;
```

`supports()` 可以变成默认方法，由 descriptor 判断。`OWNER_COMMAND` 也应该迁移成 `OwnerCommandAgentWorker`，不要留在 `TaskWorker` 内。

### 验证

1. 新增 `OwnerCommandAgentWorkerTest`。
2. `TaskWorkerTest` 不再关心 owner command 业务细节，只验证 agent 分发。
3. Dispatcher 可按 descriptor 做 lane 并发限制。

## P0-3：AI 路由还是字符串分支，无法支持本地优先

涉及文件：

- `src/main/java/com/personaos/ai/AiRouterService.java:25`
- `src/main/java/com/personaos/ai/AiRouterService.java:45`
- `src/main/java/com/personaos/ai/AiRouterService.java:50`
- `src/main/java/com/personaos/ai/AiRouterService.java:51`
- `src/main/java/com/personaos/ai/AiRouterService.java:66`
- `src/main/java/com/personaos/social/SocialMessageHandler.java:153`

### 问题

`AiRouterService` 目前只在 Claude 和 DeepSeek 两个 service 之间切换。路由输入是 `suggestedPath` 字符串，输出只有 reply 和 route。这个接口无法表达本地优先需要的关键条件：

1. 隐私等级。
2. 成本预算。
3. 延迟预算。
4. token 上限。
5. 是否允许云端。
6. 是否需要 tool calling。
7. 是否需要 embedding。
8. 失败时如何降级。

如果直接加 Ollama、LocalAI、vLLM，`AiRouterService` 会变成更大的 switch。

### 建议

建立 provider seam：

```java
interface AiProvider {
    String providerName();
    Set<AiCapability> capabilities();
    AiChatResult chat(AiRequest request);
    HealthStatus health();
}
```

新增 `AiRequest`：

```java
record AiRequest(
    String taskId,
    String lane,
    String systemPrompt,
    String userMessage,
    PrivacyLevel privacyLevel,
    QualityTier qualityTier,
    Duration latencyBudget,
    boolean allowCloud,
    Map<String, Object> metadata
) {}
```

`AiRouterService` 只做 provider 选择、fallback、日志和成本记录。Claude、DeepSeek、Ollama、LocalAI 都是 adapter。

### 验证

1. 未配置云 key 时，本地 provider 可处理低风险任务。
2. 本地 provider 失败时，只有 `allowCloud=true` 才能降级云端。
3. 每次请求写 `ai_request_log`。

## P1-1：`SocialMessageHandler` 仍是过宽的编排模块

涉及文件：

- `src/main/java/com/personaos/social/SocialMessageHandler.java:104`
- `src/main/java/com/personaos/social/SocialMessageHandler.java:114`
- `src/main/java/com/personaos/social/SocialMessageHandler.java:129`
- `src/main/java/com/personaos/social/SocialMessageHandler.java:132`
- `src/main/java/com/personaos/social/SocialMessageHandler.java:136`
- `src/main/java/com/personaos/social/SocialMessageHandler.java:137`
- `src/main/java/com/personaos/social/SocialMessageHandler.java:153`
- `src/main/java/com/personaos/social/SocialMessageHandler.java:174`

### 问题

`SocialMessageHandler` 同时处理：

1. owner command 识别。
2. 安全过滤。
3. 消息落库。
4. 长期记忆写入。
5. 认知规则。
6. 历史上下文读取。
7. 长期记忆召回。
8. prompt 组装。
9. AI 调用。
10. 草稿保存和通知。

这使它成为 shallow module：接口看起来只有 `handle(message, taskId)`，但内部知识跨度很大。后续加 RAG、MCP、更多 agent 时，这里很容易继续膨胀。

### 建议

拆出三个更深的 module：

1. `SocialIntakePipeline`：安全、owner command、消息落库、认知决策。
2. `ContextAssembler`：环境、历史、长期记忆、RAG 证据、预算控制。
3. `DraftGenerationService`：prompt、AI router、草稿保存、通知。

`SocialMessageHandler` 只负责调用这三个 module 并返回 `HandleResult`。

### 验证

1. `ContextAssemblerTest` 覆盖上下文预算和记忆为空。
2. `DraftGenerationServiceTest` 覆盖 AI 失败、草稿保存失败、通知失败。
3. `SocialMessageHandlerTest` 只测流程分支，不 mock 十多个依赖。

## P1-2：上下文拼装没有预算和来源隔离

涉及文件：

- `src/main/java/com/personaos/social/SocialMessageHandler.java:136`
- `src/main/java/com/personaos/social/SocialMessageHandler.java:137`
- `src/main/java/com/personaos/memory/longterm/service/LongTermMemoryService.java:113`
- `src/main/java/com/personaos/memory/longterm/service/LongTermMemoryService.java:120`

### 问题

当前 prompt 上下文由环境、最近历史、长期记忆直接拼接。未来加入 RAG、MCP tool result、本地模型上下文窗口后，这种字符串拼接会失控。

主要缺口：

1. 没有 token 预算。
2. 没有来源标签。
3. 没有证据引用策略。
4. 没有隐私等级。
5. 没有 prompt injection 隔离。
6. 没有记录“哪些上下文最终进了 prompt”。

### 建议

新增 `ContextAssembler` 和 `ContextBlock`：

```java
record ContextBlock(
    String sourceType,
    String sourceId,
    String content,
    int priority,
    RiskLevel risk,
    List<String> evidenceIds
) {}
```

Assembler 负责排序、截断、注入和审计。长期记忆和 RAG 都只返回 `ContextBlock`，不直接返回可拼 prompt 的大字符串。

### 验证

1. 超长历史不会挤掉高优先级安全约束。
2. 不同 owner 的记忆无法进入同一 prompt。
3. RAG 引用和 memory evidence 可在日志中追踪。

## P1-3：长期记忆治理还没有状态机

涉及文件：

- `src/main/java/com/personaos/memory/longterm/service/LongTermMemoryService.java:125`
- `src/main/java/com/personaos/memory/longterm/service/LongTermMemoryService.java:188`
- `src/main/java/com/personaos/memory/longterm/service/MemoryGovernanceService.java:61`
- `src/main/resources/db/migration/V3__add_long_term_memory_tables.sql:65`

### 问题

长期记忆已经有原子事实、证据和画像，但治理还偏弱：

1. `MemoryGovernanceService.updateStatus` 接受任意字符串后 uppercase，没有枚举或状态流转校验。
2. `source_memory_ids` 仍是 TEXT，不利于查询、审计和迁移。
3. 事实冲突、supersede、失效、人工审核还没有状态机。
4. `scoreImportance` 仍是关键词启发式。

### 建议

新增 `MemoryStatus` 枚举：

`ACTIVE / PENDING_REVIEW / REJECTED / SUPERSEDED / EXPIRED / DELETED`

新增 `MemoryTransitionPolicy`，禁止随意状态跳转。`source_memory_ids` 迁移为 JSONB 或单独 `memory_profile_source` 表。

### 验证

1. 非法 status 更新返回 400 或业务异常。
2. supersede 后旧记忆不再进入召回。
3. 控制台可按 evidence 下钻。

## P1-4：安全模型还停在消息过滤，无法覆盖 MCP/工具调用

涉及文件：

- `src/main/java/com/personaos/security/SecurityFilter.java:25`
- `src/main/java/com/personaos/security/SecurityFilter.java:56`
- `src/main/java/com/personaos/security/SecurityFilter.java:89`
- `src/main/java/com/personaos/security/SecurityFilter.java:110`

### 问题

`SecurityFilter` 主要是消息入口过滤：长度、prompt injection 关键词、白名单、群消息策略。这个对社交 MVP 有用，但不足以支撑 MCP 和 Execution Agent。

MCP/工具调用需要判断的是动作风险，而不是消息文本。比如“读取文件”和“删除文件”都可能没有危险关键词，但风险完全不同。

### 建议

新增工具风险模型：

| 风险 | 示例 | 策略 |
|---|---|---|
| L0 | 查询模型列表 | 允许 |
| L1 | 读取任务状态 | 审计 |
| L2 | 读取个人知识库 | 权限 + 审计 |
| L3 | 发消息、写文件、调用外部 API | 主人审批 |
| L4 | 删除、执行 shell、资金操作 | 默认禁止 |

新增 `ToolRiskPolicy` 和 `ApprovalPolicy`。`SecurityFilter` 保留入口过滤职责，不要扩大成万能安全模块。

### 验证

1. MCP 只读工具可直接审计执行。
2. 写操作必须生成审批草稿。
3. 高风险工具默认拒绝。

## P1-5：数据库 schema 缺少运行时调度字段和部分约束

涉及文件：

- `src/main/resources/db/migration/V1__init_core_schema.sql:47`
- `src/main/resources/db/migration/V2__add_runtime_audit_tables.sql:4`
- `src/main/resources/db/migration/V2__add_runtime_audit_tables.sql:30`
- `src/main/resources/db/migration/V3__add_long_term_memory_tables.sql:42`
- `src/main/resources/db/migration/V3__add_long_term_memory_tables.sql:59`

### 问题

当前 schema 能支持 MVP，但不够支持可靠调度和可追溯知识系统：

1. `task_snapshot` 没有 lease/claim/priority/scheduled/dependency 字段。
2. `task_run` 有 heartbeat 字段，但当前 worker 没有刷新。
3. `task_event.run_id` 没有在所有事件中贯通。
4. `memory_evidence.memory_id` 没有外键约束。
5. `memory_profile.source_memory_ids` 是 TEXT。

### 建议

分两次迁移，不要一次改太大：

1. `V4__add_task_dispatcher_fields.sql`：claim、lease、priority、scheduled、resource_key。
2. `V5__harden_memory_governance.sql`：memory status check、profile source JSONB 或 source 表、evidence 外键。

### 验证

使用 Testcontainers 跑 Flyway migration，从空库启动，验证所有索引和约束。

## P2-1：任务 ID 使用 8 位 UUID 前缀，后续会碰撞

涉及文件：

- `src/main/java/com/personaos/runtime/TaskQueue.java:63`
- `src/main/java/com/personaos/runtime/TaskQueue.java:82`
- `src/main/java/com/personaos/runtime/TaskQueue.java:204`
- `src/main/java/com/personaos/runtime/TaskState.java:28`

### 问题

8 位 UUID 前缀适合开发期日志，但作为 `task_snapshot` 主键不稳。随着任务量增加，碰撞风险会上升；碰撞时 `save` 可能变成更新已有任务或插入失败，后果很难排查。

### 建议

改为 ULID、完整 UUID 或数据库生成 ID。推荐 ULID：可读、可排序、足够唯一。

## P2-2：`toJson` 失败返回 `{}` 会隐藏入口错误

涉及文件：

- `src/main/java/com/personaos/runtime/TaskQueue.java:188`

### 问题

`toJson` 失败返回 `{}`，会把序列化错误推迟到 worker 执行时才暴露，任务进入系统后才失败。入口处应该失败得更早、更明确。

### 建议

改为抛出业务异常，或返回 `Result<String>`。Controller 层把错误转成 400/500。

## P2-3：`MemoryGovernanceService` 使用 `.last("LIMIT ...")`

涉及文件：

- `src/main/java/com/personaos/memory/longterm/service/MemoryGovernanceService.java:38`
- `src/main/java/com/personaos/memory/longterm/service/MemoryGovernanceService.java:58`
- `src/main/java/com/personaos/memory/longterm/service/MemoryGovernanceService.java:75`
- `src/main/java/com/personaos/memory/longterm/service/MemoryGovernanceService.java:95`

### 问题

当前 limit 已 clamp，SQL 注入风险较低，但 `.last()` 是 MyBatis-Plus 的逃生口，长期会形成坏模式。后续如果有人把未清洗字符串拼进去，风险会变高。

### 建议

统一使用 `Page` 查询。这个项目已经在 `TaskEventStore`、`TaskRunStore` 中使用分页模式，可以复用。

## P2-4：编码和文档一致性需要守住

观察：

1. `mvn test` 日志显示中文正常。
2. `rg` 读取迁移文件中文正常。
3. PowerShell `Get-Content` 输出部分源码注释出现 mojibake。

### 判断

这很可能是终端显示或文件读取编码差异，不一定是源码损坏。但项目里中文注释、日志、数据库 comment 很多，后续如果不同工具用 GBK/UTF-8 混写，会让文档和日志不可读。

### 建议

1. 增加 `.editorconfig`：`charset = utf-8`。
2. Maven compiler 和 surefire 保持 `-Dfile.encoding=UTF-8`。
3. CI 增加一个简单脚本，检查 Java/SQL/MD 是否可按 UTF-8 解码。

## P2-5：测试结构还缺集成级验证

当前 62 个测试通过，这是好事。但多数风险在跨模块和外部依赖：

1. Redis 丢 signal 后任务恢复。
2. PostgreSQL/Flyway 从空库启动。
3. 草稿审批过期补偿和任务状态联动。
4. AI provider 超时/失败/降级。
5. MCP 工具调用审批。
6. RAG 摄取、召回、引用。

建议引入 Testcontainers：

1. PostgreSQL 容器跑 Flyway。
2. Redis 容器验证 queue/dispatcher。
3. MockWebServer 验证 AI 和消息网关。

## 推荐整改顺序

### 第一步：收口运行时

1. `TaskWorker` 线程池配置化。
2. 新增 `TaskDispatcher` 最小版。
3. 增加 lease 字段和回收逻辑。
4. Redis 降级为 wakeup signal。

这是最高优先级，因为所有 agent、RAG、MCP 都依赖可恢复任务运行时。

### 第二步：加深 Agent seam

1. 新增 `AgentDescriptor`。
2. 迁移 owner command 到 `OwnerCommandAgentWorker`。
3. Agent lane 增加并发和风险元数据。

### 第三步：重构 AI Router

1. 新增 `AiProvider` 和 `AiRequest`。
2. Claude/DeepSeek 变成 adapter。
3. 接 Ollama provider。
4. 加请求日志和 fallback 策略。

### 第四步：统一上下文拼装

1. 新增 `ContextBlock`。
2. 新增 `ContextAssembler`。
3. 长期记忆、历史、环境、RAG 都返回 block。
4. prompt 注入要有预算和审计。

### 第五步：MCP/RAG 前的安全升级

1. 新增 `ToolRiskPolicy`。
2. 新增 `ApprovalPolicy`。
3. 高风险动作默认进入草稿审批。
4. 只读 MCP 先行，写操作后置。

## 一句话建议

PersonaOS 现在最应该做的是“加深运行时和能力接口”，而不是继续堆更多 Agent。先把任务 claim/lease、AgentDescriptor、AiProvider、ContextAssembler、ToolRiskPolicy 这五个 seam 做深，后面的多 Agent、本地模型、RAG、MCP 才不会互相污染。
