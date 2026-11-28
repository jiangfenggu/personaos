# PersonaOS 整改路线与任务拆解

日期：2026-06-07
验证基线：`mvn test` 通过，62 tests, 0 failures。

## 目标

这份文档把设计审查结果拆成可以执行的开发任务。优先级按“先保证运行时可靠，再扩 Agent/RAG/MCP”的顺序排列。

## 总体原则

1. 不先堆新 Agent，先加深 runtime、agent、AI provider、context、tool policy。
2. 不直接把 Python 框架塞进 Java 主进程。
3. Redis 不做任务事实源，PostgreSQL 做 claim、lease、run、event。
4. 所有外部动作都必须经过风险策略、审批和审计。
5. 长期记忆和 RAG 分开，最后由 `ContextAssembler` 合并。

## Epic 1：运行时可靠化

### 任务 1.1：线程池和 worker 生命周期配置化

涉及文件：

- `src/main/java/com/personaos/runtime/TaskWorker.java:46`
- `src/main/java/com/personaos/runtime/TaskWorker.java:51`
- `src/main/java/com/personaos/config/PersonaProperties.java`

问题：`TaskWorker` 使用 `Executors.newFixedThreadPool(3)`，并在 `@PostConstruct` 内直接启动守护线程。线程数、轮询间隔、开关、关闭流程都不可配置。

改法：

1. 新增 `personaos.runtime.worker.enabled`。
2. 新增 `personaos.runtime.worker.thread-pool-size`。
3. 新增 `personaos.runtime.worker.poll-interval-ms`。
4. 用 Spring `TaskExecutor` 或可关闭的 `ExecutorService` Bean。
5. 增加 `@PreDestroy` 关闭线程池。

验收：

1. 配置 `enabled=false` 时 worker 不启动。
2. 测试覆盖线程数配置。
3. 应用关闭时不会遗留非托管线程。

### 任务 1.2：新增 TaskDispatcher 最小版

涉及文件：

- 新增 `src/main/java/com/personaos/runtime/TaskDispatcher.java`
- 修改 `TaskSnapshotStore`
- 新增 Flyway `V4__add_task_dispatcher_fields.sql`

改法：

1. `task_snapshot` 增加：
   - `priority`
   - `scheduled_at`
   - `claimed_by`
   - `lease_expires_at`
   - `current_run_id`
   - `last_heartbeat_at`
   - `resource_key`
2. `TaskDispatcher` 使用条件更新 claim：
   - status = READY
   - lease 为空或已过期
   - scheduled_at 为空或已到期
3. claim 成功后交给 `AgentExecutor`。
4. Redis 只做 wakeup，不再作为唯一取任务来源。

验收：

1. 两个 dispatcher 并发 claim 同一 task，只能一个成功。
2. Redis 队列清空时，DB READY 任务仍能被执行。
3. lease 过期后任务能重新领取。

### 任务 1.3：TaskRun 心跳与恢复

涉及文件：

- `src/main/java/com/personaos/runtime/TaskRun.java`
- `src/main/java/com/personaos/runtime/TaskRunStore.java`
- `src/main/java/com/personaos/runtime/TaskWorker.java`

问题：`task_run` 有 `last_heartbeat_at`，但执行过程没有刷新。长任务或 agent graph 无法判断是否卡死。

改法：

1. `TaskRunStore.heartbeat(runId)`。
2. Worker/Agent graph 每个重要步骤刷新 heartbeat。
3. Dispatcher 扫描超时 run，写 `task_event=run_heartbeat_timeout`。

验收：

1. 模拟 run 超时，任务回到 READY 或 BLOCKED。
2. 超时事件可从 `TaskQueryController` 查到。

## Epic 2：Agent seam 加深

### 任务 2.1：引入 AgentDescriptor

涉及文件：

- `src/main/java/com/personaos/agent/AgentWorker.java:10`
- `src/main/java/com/personaos/agent/SocialAgentWorker.java`
- `src/main/java/com/personaos/runtime/TaskWorker.java:128`

改法：

新增：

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

验收：

1. `SocialAgentWorker` 暴露 descriptor。
2. `TaskWorker` 不再通过 `supports` 做任意逻辑匹配。
3. 后续 dispatcher 可以读取 lane 并发配置。

### 任务 2.2：OwnerCommand 迁移为 Agent

涉及文件：

- `src/main/java/com/personaos/runtime/TaskWorker.java:139`
- `src/main/java/com/personaos/runtime/TaskWorker.java:156`

问题：`OWNER_COMMAND` 仍是 `TaskWorker` 内置分支，破坏调度与业务执行分离。

改法：

1. 新增 `OwnerCommandAgentWorker`。
2. 从 `TaskWorker` 删除 owner command 特殊分支。
3. `OwnerCommandAgentWorker` 依赖 `DraftService`、`MessageDeliveryService`、`OwnerIdentityService`。

验收：

1. `TaskWorkerTest` 只验证 agent 分发。
2. `OwnerCommandAgentWorkerTest` 验证 y/n/e 命令。

### 任务 2.3：新增第一个只读 ResearchAgentWorker

目标：验证多 Agent lane，但不引入高风险动作。

职责：

1. 接受 `RESEARCH_QUERY` task。
2. 只读查询 docs/RAG。
3. 输出草稿或总结。
4. 不发消息、不写外部系统。

验收：

1. 能查询 PersonaOS docs。
2. 输出写入 task event。
3. 默认风险等级 L1。

## Epic 3：AI Router 重构

### 任务 3.1：新增 AiProvider 和 AiRequest

涉及文件：

- `src/main/java/com/personaos/ai/AiRouterService.java:45`
- `src/main/java/com/personaos/ai/ClaudeService.java`
- `src/main/java/com/personaos/ai/DeepSeekService.java`

改法：

1. 新增 `AiProvider`。
2. 新增 `AiRequest`。
3. 新增 `AiCapability`。
4. Claude/DeepSeek 改为 adapter。
5. `AiRouterService` 注入 `List<AiProvider>`。

验收：

1. `AiRouterServiceTest` 覆盖 active provider、suggested route、fallback。
2. 业务层不再直接知道 Claude/DeepSeek service。

### 任务 3.2：接入 OllamaProvider

配置：

```yaml
personaos:
  ai:
    ollama:
      enabled: true
      base-url: http://localhost:11434
      chat-model: qwen2.5:7b
      embedding-model: nomic-embed-text
```

验收：

1. 没有云端 API key 时，本地低风险任务可返回结果。
2. Ollama 不可用时有明确错误和 health 状态。

### 任务 3.3：AI 请求审计

新增表：

- `ai_request_log`

字段：

- `request_id`
- `task_id`
- `agent_name`
- `provider`
- `model`
- `privacy_level`
- `input_tokens`
- `output_tokens`
- `latency_ms`
- `success`
- `error_message`

验收：

1. 每次 AI 调用都可追踪。
2. 控制台能按 task 查询 AI 调用。

## Epic 4：上下文拼装统一化

### 任务 4.1：新增 ContextBlock

涉及文件：

- `src/main/java/com/personaos/social/SocialMessageHandler.java:136`
- `src/main/java/com/personaos/social/SocialMessageHandler.java:137`
- `src/main/java/com/personaos/memory/longterm/service/LongTermMemoryService.java:113`

改法：

```java
public record ContextBlock(
    String sourceType,
    String sourceId,
    String content,
    int priority,
    RiskLevel risk,
    List<String> evidenceIds
) {}
```

验收：

1. 历史、环境、记忆都能转成 block。
2. 单测覆盖排序和截断。

### 任务 4.2：新增 ContextAssembler

职责：

1. 合并环境、最近历史、长期记忆、RAG、MCP tool result。
2. 按 token 预算裁剪。
3. 记录进入 prompt 的 block。
4. 防止低优先级上下文挤掉系统安全约束。

验收：

1. 超长历史不会挤掉安全规则。
2. 不同 owner 的 block 不会混入。
3. 召回审计能看到最终注入内容。

## Epic 5：长期记忆治理

### 任务 5.1：MemoryStatus 枚举和状态机

涉及文件：

- `src/main/java/com/personaos/memory/longterm/service/MemoryGovernanceService.java:61`
- `src/main/resources/db/migration/V3__add_long_term_memory_tables.sql`

改法：

1. 新增 `MemoryStatus`。
2. 新增 `MemoryTransitionPolicy`。
3. `updateStatus` 禁止任意字符串。
4. DB 增加 check constraint。

验收：

1. 非法状态更新失败。
2. `SUPERSEDED` 记忆不参与召回。

### 任务 5.2：source_memory_ids 结构化

涉及文件：

- `src/main/resources/db/migration/V3__add_long_term_memory_tables.sql:65`

改法二选一：

1. `source_memory_ids JSONB`。
2. 新表 `memory_profile_source(profile_id, memory_id)`。

推荐第二种，查询和约束更清楚。

## Epic 6：审批和通道可靠性

### 任务 6.1：Draft 持久化到 PostgreSQL

涉及文件：

- `src/main/java/com/personaos/approval/service/DraftService.java:113`
- `src/main/java/com/personaos/approval/service/DraftService.java:148`
- `src/main/java/com/personaos/approval/service/DraftService.java:353`

问题：草稿正文只存 Redis，Redis TTL 到期后只能通过 task state 知道过期，不能审计草稿内容和审批历史。

改法：

1. 新增 `draft_message` 表。
2. Redis 只存审批现场缓存。
3. 每次 status 更新同时写 DB。
4. Redis 过期后仍可从 DB 查看草稿历史。

验收：

1. Redis 清空后，控制台仍能看到历史草稿。
2. 补偿任务能基于 DB 状态运行。

### 任务 6.2：DraftId 改为更长 ID 或按 task scoped

涉及文件：

- `src/main/java/com/personaos/approval/service/DraftService.java:113`

问题：6 位 UUID 前缀适合人工输入，但碰撞风险存在。

改法：

1. 保留短码用于主人命令。
2. DB 主键使用完整 UUID。
3. 短码增加唯一索引和过期作用域。

验收：

1. 短码碰撞时自动重试生成。
2. 命令仍可用短码。

### 任务 6.3：通知失败不应直接丢失草稿

涉及文件：

- `src/main/java/com/personaos/approval/service/DraftService.java:148`
- `src/main/java/com/personaos/approval/service/DraftService.java:291`
- `src/main/java/com/personaos/approval/service/DraftService.java:325`

问题：草稿已保存后 `notifyOwner` 失败会抛异常，上层会把任务标失败。草稿其实已经存在，但主人可能没收到通知。

改法：

1. 草稿状态增加 `PENDING_NOTIFY` / `NOTIFY_FAILED`。
2. 通知失败写事件，但任务进入 `BLOCKED` 或 `SUSPENDED`，不要直接失败。
3. 增加重新通知接口。

验收：

1. 网关不可用时草稿仍可在控制台看到。
2. 恢复网关后可重新通知。

### 任务 6.4：MessageDeliveryService 建立通道注册表

涉及文件：

- `src/main/java/com/personaos/channel/MessageDeliveryService.java:43`

问题：每次发送都 stream 查找 channel。当前没问题，但后续通道增多后需要检测重复 channel、启用状态和健康状态。

改法：

1. 初始化 `Map<String, MessageChannel>`。
2. 启动时检测重复 channel。
3. 增加 `listChannels()` 和 health。

验收：

1. 重复 channel bean 启动失败。
2. 控制台可列出通道状态。

### 任务 6.5：WechatGatewayClient 复用 OkHttpClient

涉及文件：

- `src/main/java/com/personaos/wechat/WechatGatewayClient.java:174`
- `src/main/java/com/personaos/wechat/WechatGatewayClient.java:176`
- `src/main/java/com/personaos/wechat/WechatGatewayClient.java:195`

问题：每次发送都新建 `OkHttpClient`，重试等待使用 `Thread.sleep` 阻塞执行线程。MVP 可用，但高并发时浪费连接池，也会阻塞 agent lane。

改法：

1. `OkHttpClient` 做成 Bean 或懒加载单例。
2. 重试策略抽成 `RetryPolicy`。
3. 长期改为异步发送或让 dispatcher 重新调度 retry。

验收：

1. 单测验证 client 复用。
2. 5xx 重试仍保留。
3. 中断时能正确恢复 interrupt flag。

## Epic 7：认知规则和安全策略

### 任务 7.1：规则注册外部化

涉及文件：

- `src/main/java/com/personaos/cognition/CognitionEngine.java:72`
- `src/main/java/com/personaos/cognition/CognitionEngine.java:73`
- `src/main/java/com/personaos/cognition/CognitionEngine.java:74`
- `src/main/java/com/personaos/cognition/CognitionEngine.java:75`
- `src/main/java/com/personaos/cognition/CognitionEngine.java:76`

问题：规则集合在代码里 new，顺序和启用状态不可配置。

改法：

1. 把规则做成 Spring Bean。
2. 用 `@Order` 控制优先级。
3. 配置控制启用/禁用。

验收：

1. 禁用某条规则后行为改变。
2. 新增规则不改 `CognitionEngine`。

### 任务 7.2：价值评分不要直接进入主链路

涉及文件：

- `src/main/java/com/personaos/cognition/CognitionEngine.java:113`
- `src/main/java/com/personaos/cognition/CognitionEngine.java:118`

问题：TODO 计划接 Qwen2 做价值评分，但如果直接在 CognitionEngine 同步调用 LLM，会让安全决策链变慢且不稳定。

改法：

1. 硬规则同步执行。
2. 价值评分异步或带超时。
3. 评分失败默认走保守策略。
4. 评分结果写 `task_event`。

验收：

1. LLM 评分服务超时时主链路不挂死。
2. 评分结果可审计。

### 任务 7.3：ToolRiskPolicy 先于 MCP

在接 MCP 前先做：

1. `RiskLevel` 枚举。
2. `ToolRiskPolicy`。
3. `ApprovalPolicy`。
4. `ToolCallAuditStore`。

验收：

1. L3 工具调用必须进入审批。
2. L4 工具默认拒绝。
3. 所有 tool call 有 task event。

## Epic 8：配置和环境治理

### 任务 8.1：配置分组重构

涉及文件：

- `src/main/java/com/personaos/config/PersonaProperties.java:58`
- `src/main/java/com/personaos/config/PersonaProperties.java:67`
- `src/main/java/com/personaos/config/PersonaProperties.java:74`
- `src/main/java/com/personaos/config/PersonaProperties.java:107`
- `src/main/java/com/personaos/config/PersonaProperties.java:117`
- `src/main/java/com/personaos/config/PersonaProperties.java:129`

问题：`PersonaProperties` 越来越像总配置桶。AI、runtime、RAG、MCP、channel、owner 都会继续膨胀。

改法：

拆成：

1. `AiProperties`
2. `RuntimeProperties`
3. `ChannelProperties`
4. `MemoryProperties`
5. `RagProperties`
6. `McpProperties`
7. `OwnerProperties`

验收：

1. 配置类职责单一。
2. 配置元数据可生成。
3. 单测覆盖默认值。

### 任务 8.2：配置校验

问题：很多配置缺少 `@Validated` 和约束，比如 timeout、maxRetries、baseUrl。

改法：

1. 配置类加 `@Validated`。
2. 数字字段加 `@Min` / `@Max`。
3. URL 字段加格式校验。
4. enabled=true 但缺 key/token 时启动提示明确。

验收：

1. 非法配置启动失败并给明确错误。
2. disabled 通道不要求 token。

## 推荐执行顺序

| 顺序 | 任务 | 原因 |
|---:|---|---|
| 1 | Worker 生命周期配置化 | 改动小，马上降低运行风险 |
| 2 | TaskDispatcher + lease | 后续所有 agent 的运行基础 |
| 3 | AgentDescriptor | 多 Agent 扩展前必须做 |
| 4 | OwnerCommandAgentWorker | 消除 TaskWorker 内业务分支 |
| 5 | AiProvider/AiRequest | 接 Ollama、本地优先前必须做 |
| 6 | ContextAssembler | RAG/MCP 进 prompt 前必须做 |
| 7 | Draft DB 持久化 | 真实使用时审批链路更可靠 |
| 8 | ToolRiskPolicy | MCP 前置安全条件 |
| 9 | pgvector RAG | 有上下文预算后再做 |
| 10 | MCP Java SDK | 有工具风险策略后再做 |

## 最小下一个 PR 建议

下一个 PR 不要同时做 RAG/MCP。建议只做：

1. `RuntimeProperties`。
2. `TaskWorker` 线程池配置化和 `@PreDestroy`。
3. `TaskEventKind` 常量或枚举。
4. `TaskQueue.shortTaskId()` 改完整 UUID/ULID。
5. 补测试。

这个 PR 风险低，但能把后续大改的基础打稳。
