> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 多 Agent 并行控制与流程流转设计

> 参考资料：Hermes Agent 的
> [Kanban (Multi-Agent Board)](https://hermes-agent.lzw.me/docs/en/user-guide/features/kanban)
> 文档。该方案结合 PersonaOS 当前 Java/Spring Boot 项目的运行时实现：
> `TaskQueue`、`TaskWorker`、`TaskSnapshotStore`、`TaskTransitionPolicy`、
> `MessageHandler`、`DraftService` 以及 PostgreSQL 任务快照表。

## 1. 结论

PersonaOS 当前已经具备多 Agent 并行运行时的雏形：

- Redis 负责高低优先级队列：`task:queue:high`、`task:queue:normal`。
- `TaskWorker` 用固定 3 线程池并发消费任务。
- PostgreSQL 的 `task_snapshot` 保存任务当前状态。
- `task_state_transition` 保存状态流转历史。
- `TaskTransitionPolicy` 集中约束状态机，避免非法流转。
- `DraftService` 已经实现 `SUSPENDED -> RESUMED -> DONE/FAILED`
  这类人工审批恢复链路。

下一步如果要做真正的多 Agent 并行，不建议先扩很多 Agent 类，而应该先补齐
“任务板内核”的运行时不变量：

1. 任务必须先进入可调度状态，再被 Agent 原子领取。
2. 每次执行尝试必须有独立 `run` 记录。
3. Worker 必须定期 heartbeat，超时后可回收。
4. 并行度需要按全局、Agent 类型、资源锁三层限制。
5. 父子任务和依赖完成后，子任务才能晋升为可执行任务。
6. 所有状态变化都要追加事件日志，而不是只覆盖当前状态。

Hermes Kanban 的核心价值不是“看板 UI”，而是用一个持久化任务板协调多个
Agent：任务、运行尝试、事件、领取锁、超时回收、失败熔断、依赖晋升。

## 2. Hermes Kanban 可借鉴的机制

Hermes Kanban 文档中的几个设计点，适合迁移到 PersonaOS：

| Hermes 机制 | 对 PersonaOS 的意义 |
|---|---|
| Durable task board | 任务板是事实源，不能只依赖内存或临时队列。PersonaOS 已经用 PostgreSQL 做快照，可继续深化。 |
| Dispatcher claim | Dispatcher 原子领取 ready 任务，避免多个 Agent 同时处理同一任务。PersonaOS 当前 Redis `leftPop` 后缺少 DB 租约。 |
| `task_runs` one row per attempt | 每次执行尝试独立记录，便于重试、失败复盘、成本统计。当前只有状态流转，没有 run 粒度。 |
| `task_events` append-only | 生命周期、人工编辑、Worker 遥测分开记录。当前 `task_state_transition` 可扩展为事件日志。 |
| Heartbeat and stale reclaim | 长任务必须证明自己还活着；超时未 heartbeat 的任务可回收。PersonaOS 当前 RUNNING 卡死后没有自动恢复。 |
| Parent/child promotion | 父任务完成后子任务自动从 todo 晋升为 ready。适合内容、研究、执行 Agent 的流水线。 |
| Respawn guard / circuit breaker | 失败过多、认证/限流错误、已有成功结果等场景不应无限重试。PersonaOS 当前只有 `retryCount >= 3`。 |
| Dashboard manual orchestration | 人可以拖拽、阻塞、归档、重排优先级。PersonaOS 后续控制台可以复用这类语义。 |

Hermes 明确把本地 Kanban 设计为单机 SQLite + 本机 dispatcher。PersonaOS 是服务端
Java 项目，可以用 PostgreSQL 承担更强的一致性能力，同时让 Redis 继续做唤醒信号
或轻量队列。

## 3. 当前项目能直接复用的部分

### 3.1 运行时队列

`TaskQueue` 已有两个队列：

- `HIGH_QUEUE`：主人命令、审批命令、紧急任务。
- `NORMAL_QUEUE`：普通社交回复任务。

这可以直接映射为多 Agent 的优先级通道。后续不需要废掉 Redis，但 Redis 应该只做
“有活了”的调度信号，最终是否能执行应由 PostgreSQL 的原子领取决定。

### 3.2 Worker 并发执行

`TaskWorker` 当前使用：

```java
Executors.newFixedThreadPool(3)
```

这是最小并行模型。它可以演进为：

- 全局并发：例如最多 6 个任务同时运行。
- Agent 维度并发：社交 Agent 2 个、研究 Agent 2 个、执行 Agent 1 个。
- 资源维度并发：同一个微信联系人、同一个外部账号、同一个支付/发布渠道一次只允许一个任务。

### 3.3 状态机与快照

`TaskStatus` 已有：

```text
QUEUED / RUNNING / SUSPENDED / RESUMED / DONE / FAILED
```

`TaskStep` 已有：

```text
QUEUED / RETRY_QUEUED / RUNNING / COGNITION / RISK_REVIEW
GENERATE_DRAFT / AWAITING_APPROVAL / RESUMED / SENDING
COMPLETED / FAILED
```

这个拆分是正确的：`status` 表示生命周期，`step` 表示业务卡点。多 Agent 后也应
继续保留这个边界。

### 3.4 审批挂起/恢复链路

当前微信回复链路已经是一个标准的人机协作流程：

```text
QUEUED
-> RUNNING
-> SUSPENDED / AWAITING_APPROVAL
-> RESUMED / SENDING
-> DONE / COMPLETED
```

这可以直接推广到高风险 Agent：

- 执行 Agent 写文件、发布内容、调用外部系统前进入审批。
- 财务或账号类操作进入 `SUSPENDED / RISK_REVIEW`。
- 主人确认后进入 `RESUMED / SENDING` 或 `RESUMED / EXECUTING`。

### 3.5 认知规则与经验记忆

`CognitionEngine`、`cognition.rules.*`、`ProceduralMemoryService` 可以作为
Agent 调度前的决策层：

- 判断任务是否允许自动执行。
- 判断任务应该分派给哪个 Agent。
- 读取历史经验，调整任务优先级、模型路由、审批策略。

### 3.6 已规划的 Agent 边界

`docs/personaos-architecture.md` 中已经把 Agent 层拆成：

- Social Agent：当前已实现。
- Content Agent：规划中。
- Research Agent：规划中。
- Execution Agent：规划中。

这说明当前项目适合引入“Agent lane”概念，而不是让所有任务继续挤在一个
`TaskWorker` 里。

## 4. 多 Agent 并行应该怎么控制

### 4.1 控制原则

多 Agent 并行不是“多开线程”这么简单。建议遵守四条原则：

1. **任务领取必须原子化**
   同一任务只能被一个 Agent 领取。Redis `leftPop` 只能保证队列元素被取走，
   不能表达领取租约、心跳、超时回收。

2. **并发限制必须分层**
   需要同时控制全局并发、Agent 类型并发、资源锁并发。

3. **运行尝试必须可审计**
   同一个任务可能重试多次，每次尝试都要有 `run_id`，不能只覆盖
   `task_snapshot.status`。

4. **任务完成必须可晋升依赖**
   父任务完成后，依赖它的子任务才能从 `TODO/QUEUED` 进入 `READY`。

### 4.2 建议的并发控制模型

新增一个调度层 `TaskDispatcher`，它不直接执行业务，只负责：

1. 扫描 PostgreSQL 中可执行任务。
2. 按优先级、计划时间、依赖状态排序。
3. 检查全局/Agent/资源并发额度。
4. 原子 claim 一条任务。
5. 创建 `task_run`。
6. 投递给对应 Agent executor。

推荐领取逻辑：

```sql
UPDATE task_snapshot
SET status = 'RUNNING',
    claimed_by = :agent_name,
    claim_token = :claim_token,
    lease_expires_at = now() + interval '5 minutes',
    current_run_id = :run_id,
    updated_at = now()
WHERE task_id = :task_id
  AND status = 'READY'
  AND current_run_id IS NULL
RETURNING *;
```

如果要批量领取，可使用 PostgreSQL 行锁：

```sql
SELECT task_id
FROM task_snapshot
WHERE status = 'READY'
  AND scheduled_at <= now()
ORDER BY priority DESC, created_at ASC
FOR UPDATE SKIP LOCKED
LIMIT :n;
```

Redis 的角色调整为：

```text
任务创建 -> 写 PostgreSQL -> 写 Redis 唤醒信号
Dispatcher 被唤醒 -> 从 PostgreSQL 原子领取 READY 任务
Worker 执行 -> heartbeat / complete / block / fail
```

这样即使 Redis 丢消息，也可以靠 PostgreSQL 周期扫描恢复。

### 4.3 三层并发额度

建议配置：

```yaml
personaos:
  runtime:
    max-global-runs: 6
    agents:
      social:
        max-runs: 2
      research:
        max-runs: 2
      content:
        max-runs: 1
      execution:
        max-runs: 1
    resource-locks:
      wechat-conversation:
        max-runs-per-key: 1
      external-account:
        max-runs-per-key: 1
```

资源锁建议按任务类型生成：

| 任务类型 | 资源锁 key |
|---|---|
| `SOCIAL_REPLY` | `wechat:conversation:{fromId or groupId}` |
| `OWNER_COMMAND` | `owner:{ownerId}` |
| `CONTENT_PRODUCTION` | `content:topic:{topicHash}` |
| `RESEARCH` | `research:source:{domain}` |
| `EXECUTION` | `tool:{toolName}:{targetAccount}` |

这能避免两个 Agent 同时给同一个人发消息、同时改同一篇内容、同时操作同一个账号。

### 4.4 Agent lane

多 Agent 不建议共享一个大 `switch(taskType)`。可以建立统一接口：

```java
public interface AgentWorker {
    String agentName();
    boolean supports(TaskState task);
    AgentRunResult run(TaskState task, TaskRunContext context);
}
```

然后实现：

- `SocialAgentWorker`
- `ResearchAgentWorker`
- `ContentAgentWorker`
- `ExecutionAgentWorker`

`TaskDispatcher` 只负责挑选合适的 worker，不关心具体业务。

## 5. 流程流转怎么实现

### 5.1 建议状态机

在现有状态基础上，建议增加 `READY`、`BLOCKED`、`ARCHIVED`：

```mermaid
stateDiagram-v2
    [*] --> QUEUED: create
    QUEUED --> READY: dependencies satisfied / scheduled_at reached
    READY --> RUNNING: dispatcher claim
    RUNNING --> SUSPENDED: human approval / risk review
    SUSPENDED --> RESUMED: owner approved
    RESUMED --> RUNNING: continue execution
    RUNNING --> DONE: completed
    RESUMED --> DONE: final action completed
    RUNNING --> READY: retry / lease reclaimed
    RUNNING --> BLOCKED: circuit breaker / needs input
    SUSPENDED --> BLOCKED: timeout / rejected but recoverable
    BLOCKED --> READY: manual unblock
    DONE --> ARCHIVED: hide from active board
    FAILED --> ARCHIVED: hide from active board
    BLOCKED --> ARCHIVED: abandon
    DONE --> [*]
    FAILED --> [*]
    ARCHIVED --> [*]
```

如果短期不想改太多，也可以先把 `QUEUED` 拆成两个 step：

- `QUEUED / WAITING_DEPENDENCY`
- `QUEUED / READY`

但长期建议把 `READY` 做成正式 `TaskStatus`，因为它是 dispatcher 原子领取的前置条件。

### 5.2 任务创建流

```mermaid
sequenceDiagram
    autonumber
    participant API as WechatController / Scheduler / Console
    participant Planner as Orchestrator
    participant DB as PostgreSQL
    participant Redis as Redis Signal
    participant Dispatcher as TaskDispatcher

    API->>Planner: create root task
    Planner->>DB: insert task_snapshot(QUEUED)
    Planner->>DB: insert task_event(created)
    Planner->>DB: insert child tasks + dependencies
    Planner->>DB: promote tasks with no blockers to READY
    Planner->>Redis: publish wakeup
    Redis-->>Dispatcher: wakeup
    Dispatcher->>DB: claim READY task atomically
```

### 5.3 Worker 执行流

```mermaid
sequenceDiagram
    autonumber
    participant Dispatcher as TaskDispatcher
    participant Run as task_run
    participant Agent as AgentWorker
    participant Store as TaskSnapshotStore
    participant Event as task_event

    Dispatcher->>Run: create run(attempt=N, status=RUNNING)
    Dispatcher->>Store: READY -> RUNNING, current_run_id=runId
    Agent->>Event: spawned
    loop long operation
        Agent->>Run: heartbeat
        Agent->>Event: heartbeat
    end
    alt completed
        Agent->>Run: outcome=success, summary
        Agent->>Store: RUNNING -> DONE
        Agent->>Event: completed
        Dispatcher->>Store: promote children to READY
    else needs human approval
        Agent->>Store: RUNNING -> SUSPENDED
        Agent->>Event: blocked/approval_requested
    else failed but retryable
        Agent->>Run: outcome=failed
        Agent->>Store: RUNNING -> READY
        Agent->>Event: spawn_failed / retry
    else failed too many times
        Agent->>Run: outcome=gave_up
        Agent->>Store: RUNNING -> BLOCKED
        Agent->>Event: gave_up
    end
```

### 5.4 审批恢复流

PersonaOS 已有主人 `y/n/e` 审批。多 Agent 化后，审批流可以统一为：

```text
RUNNING
-> SUSPENDED / AWAITING_APPROVAL
-> RESUMED / SENDING or EXECUTING
-> DONE / COMPLETED
```

拒绝时不要所有场景都进 `FAILED`。建议区分：

- 主人明确拒绝且任务不可继续：`FAILED`。
- 主人要求补充信息或以后再做：`BLOCKED`。
- 审批超时：`BLOCKED` 或 `FAILED`，取决于任务类型。

## 6. 建议新增的数据结构

### 6.1 扩展 `task_snapshot`

建议新增字段：

| 字段 | 用途 |
|---|---|
| `board_id` | 支持多项目、多看板。 |
| `assignee_agent` | 指定由哪个 Agent 处理。 |
| `priority` | 排序与抢占。 |
| `scheduled_at` | 定时任务到点后才 READY。 |
| `claimed_by` | 当前领取者。 |
| `claim_token` | 防止非持有者误更新。 |
| `lease_expires_at` | 租约过期时间。 |
| `last_heartbeat_at` | 长任务存活证明。 |
| `current_run_id` | 当前运行尝试。 |
| `consecutive_failures` | 连续失败次数。 |
| `max_retries` | 任务级重试上限。 |
| `result_summary` | 完成后的摘要交接。 |
| `archived_at` | 是否归档。 |
| `idempotency_key` | 自动化/webhook 创建任务时防重复。 |

### 6.2 新增 `task_run`

```sql
CREATE TABLE IF NOT EXISTS task_run (
    run_id UUID PRIMARY KEY,
    task_id VARCHAR(64) NOT NULL,
    agent_name VARCHAR(64) NOT NULL,
    attempt INTEGER NOT NULL,
    status VARCHAR(32) NOT NULL,
    claim_token VARCHAR(128) NOT NULL,
    started_at TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    last_heartbeat_at TIMESTAMP WITHOUT TIME ZONE,
    ended_at TIMESTAMP WITHOUT TIME ZONE,
    outcome VARCHAR(32),
    summary TEXT,
    error_message TEXT,
    metadata JSONB
);
```

`task_run` 解决的是“这个任务第几次由哪个 Agent 跑、跑到哪里、怎么结束”的问题。

### 6.3 新增或升级 `task_event`

当前 `task_state_transition` 可以保留，但建议演进为更通用的事件表：

```sql
CREATE TABLE IF NOT EXISTS task_event (
    id BIGSERIAL PRIMARY KEY,
    task_id VARCHAR(64) NOT NULL,
    run_id UUID,
    kind VARCHAR(64) NOT NULL,
    payload JSONB,
    operator VARCHAR(64),
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);
```

事件类型建议分三类：

- 生命周期：`created`、`promoted`、`claimed`、`completed`、`blocked`、
  `unblocked`、`archived`。
- 人工编辑：`assigned`、`edited`、`reprioritized`、`status_changed`。
- Worker 遥测：`spawned`、`heartbeat`、`reclaimed`、`timed_out`、
  `stale`、`gave_up`、`protocol_violation`。

这样后续控制台、复盘、记忆进化都可以只订阅事件。

### 6.4 新增依赖表

```sql
CREATE TABLE IF NOT EXISTS task_dependency (
    task_id VARCHAR(64) NOT NULL,
    depends_on_task_id VARCHAR(64) NOT NULL,
    PRIMARY KEY (task_id, depends_on_task_id)
);
```

晋升规则：

```sql
UPDATE task_snapshot t
SET status = 'READY',
    updated_at = now()
WHERE t.status = 'QUEUED'
  AND t.scheduled_at <= now()
  AND NOT EXISTS (
      SELECT 1
      FROM task_dependency d
      JOIN task_snapshot p ON p.task_id = d.depends_on_task_id
      WHERE d.task_id = t.task_id
        AND p.status <> 'DONE'
  );
```

## 7. 可提升点

### 7.1 `TaskWorker` 并发数硬编码

当前固定 3 线程，建议移到配置，并按 Agent lane 拆分线程池。

### 7.2 缺少任务领取租约

当前 Redis `leftPop` 后，如果 Worker 进程崩溃，任务可能停留在 `RUNNING`，
但没有 lease/heartbeat/reclaim 机制自动恢复。

### 7.3 入队顺序存在一致性风险

当前 `TaskQueue.push` 先写 Redis，再写 PostgreSQL 快照。如果 Redis 写成功但
快照写失败，Worker 取到任务后会找不到快照。建议调整为：

```text
写 PostgreSQL task_snapshot
-> 写 task_event(created)
-> 写 Redis wakeup signal
```

并增加周期扫描，避免 Redis 信号丢失。

### 7.4 缺少 `READY` 状态

现在 `QUEUED` 同时表达“刚创建”“等待重试”“可以执行”。多 Agent 下需要把
“可以被领取”单独建模为 `READY`，否则依赖、计划时间、资源锁都会混在一起。

### 7.5 缺少运行尝试记录

`task_state_transition` 能说明状态变化，但不能清楚表达第几次尝试、哪个 Agent、
是否 heartbeat、耗时、摘要、错误类型。建议引入 `task_run`。

### 7.6 失败策略太粗

当前 `retryCount >= 3` 后失败。后续建议区分：

- 业务拒绝：直接 `FAILED`。
- 临时网络错误：可重试。
- 鉴权、额度、429：进入 `BLOCKED`，等待人工处理或窗口恢复。
- Agent 成功退出但没有上报完成：`protocol_violation`，直接阻塞复盘。

### 7.7 短 taskId 有碰撞风险

当前 `UUID.randomUUID().toString().substring(0, 8)` 足够开发期使用，但多 Agent
和自动化任务增多后建议改为完整 UUID、ULID 或数据库生成 ID。

### 7.8 控制台和查询接口缺失

Hermes Kanban 的强项之一是 CLI/Dashboard 双界面。PersonaOS 后续至少需要：

- 查询任务板：按状态、Agent、优先级、更新时间筛选。
- 查看任务详情：快照、run、event、原始输入、结果摘要。
- 人工操作：暂停、恢复、阻塞、解除阻塞、归档、重排优先级、转派 Agent。
- 实时更新：SSE 或 WebSocket。

## 8. 推荐落地路线

### 阶段 1：低风险补强当前运行时

目标：不大改业务，只提升可靠性。

- 把 `TaskWorker` 线程数做成配置。
- 调整入队顺序为先 PostgreSQL、后 Redis。
- 新增 `READY` 状态，`QUEUED -> READY -> RUNNING`。
- 新增 `BLOCKED` 状态，用于可恢复的人类介入。
- 给 `task_snapshot` 加 `priority`、`assignee_agent`、`scheduled_at`。

### 阶段 2：引入 run/event

目标：让每次执行可审计、可恢复。

- 新增 `task_run` 表。
- 新增 `task_event` 表，或扩展 `task_state_transition`。
- `TaskSnapshotStore` 写状态时同步写事件。
- `TaskWorker` 执行前创建 run，执行后关闭 run。
- 长任务每隔固定时间 heartbeat。

### 阶段 3：引入 TaskDispatcher

目标：把“取任务”和“执行业务”解耦。

- `TaskDispatcher` 从 DB 原子 claim `READY` 任务。
- `TaskQueue` 从真正队列降级为 wakeup signal。
- 支持 lease 过期回收。
- 支持全局并发和 Agent 并发限制。
- 支持资源锁。

### 阶段 4：拆 Agent lane

目标：让 Social、Research、Content、Execution 变成独立执行单元。

- 定义 `AgentWorker` 接口。
- 迁移当前社交回复逻辑到 `SocialAgentWorker`。
- 新增 `ResearchAgentWorker`，只读外部信息，不做高风险动作。
- 新增 `ContentAgentWorker`，生成内容草稿，默认进入审批。
- 新增 `ExecutionAgentWorker`，所有 L2/L3 动作必须走安全和审批策略。

### 阶段 5：控制台与复盘

目标：让主人能看到、干预、复盘多 Agent 并行。

- 提供 `/api/tasks` 查询接口。
- 提供 `/api/tasks/{id}/events`、`/runs`。
- 提供暂停、恢复、阻塞、归档、转派接口。
- 将失败事件回流到 `ProceduralMemoryService`。

## 9. 推荐的最终架构

```mermaid
flowchart TB
    Ingress["微信 / 定时器 / 控制台"] --> Orchestrator["Orchestrator<br/>拆任务、建依赖"]
    Orchestrator --> Store[("PostgreSQL<br/>task_snapshot / task_run / task_event / dependency")]
    Orchestrator --> Signal[("Redis<br/>wakeup signal")]

    Signal --> Dispatcher["TaskDispatcher<br/>claim READY tasks"]
    Dispatcher --> Store

    Dispatcher --> Social["SocialAgentWorker"]
    Dispatcher --> Research["ResearchAgentWorker"]
    Dispatcher --> Content["ContentAgentWorker"]
    Dispatcher --> Execution["ExecutionAgentWorker"]

    Social --> Store
    Research --> Store
    Content --> Store
    Execution --> Store

    Store --> Dashboard["控制台 / 看板 / 审计"]
    Store --> Memory["ProceduralMemoryService<br/>失败复盘和经验回流"]
    Execution --> Approval["DraftService / Owner Approval"]
    Content --> Approval
```

## 10. 对当前代码的最小改造建议

优先级从高到低：

1. 在 `TaskStatus` 增加 `READY`、`BLOCKED`、`ARCHIVED`。
2. 在 `TaskTransitionPolicy` 增加合法流转：
   `QUEUED -> READY -> RUNNING`、`RUNNING -> BLOCKED`、
   `BLOCKED -> READY`、终态到 `ARCHIVED`。
3. 在 `task_snapshot` 增加调度字段：
   `priority`、`assignee_agent`、`scheduled_at`、`claimed_by`、
   `lease_expires_at`、`current_run_id`、`last_heartbeat_at`。
4. 新增 `task_run`，先让当前 `TaskWorker` 每次执行都写一条 run。
5. 新增一个 `TaskDispatcher`，初期仍可投递到现有 `TaskWorker.processTask`。
6. 把 `TaskWorker` 的固定线程池改成配置项。
7. 把 Redis 队列从“任务事实源”降级为“唤醒信号”，DB 负责可执行任务扫描。
8. 后续再拆 `SocialAgentWorker`、`ResearchAgentWorker`、`ContentAgentWorker`、
   `ExecutionAgentWorker`。

这条路线能保留你当前已经做好的任务状态机和审批链路，同时把并行、多 Agent、
恢复、审计这几件事补到运行时核心里。
