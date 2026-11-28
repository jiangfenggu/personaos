> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 任务状态机与 PostgreSQL 快照持久化说明

## 这次写了什么

本次把 PersonaOS 的任务运行时从“字符串状态 + Redis 快照”升级为“正式状态机 + PostgreSQL 持久化快照”。

新增核心代码：

- `TaskStatus`：任务生命周期枚举，固定为 `QUEUED / RUNNING / SUSPENDED / RESUMED / DONE / FAILED`。
- `TaskStep`：任务业务步骤枚举，用于说明任务卡在哪一步，例如 `RISK_REVIEW`、`AWAITING_APPROVAL`、`SENDING`。
- `TaskTransitionPolicy`：状态流转白名单，集中禁止非法流转，例如 `DONE -> RUNNING`。
- `TaskState`：`task_snapshot` 表实体，只保存任务最新快照。
- `TaskStateTransition`：`task_state_transition` 表实体，保存每一次状态流转日志。
- `TaskSnapshotStore`：任务状态机唯一写入口，负责校验流转、更新快照、写入流转日志。
- `TaskStateMapper` / `TaskStateTransitionMapper`：MyBatis-Plus Mapper。

更新已有链路：

- `TaskQueue`：Redis 仍负责队列，但入队时创建 PostgreSQL 初始快照。
- `TaskWorker`：领取任务后写 `RUNNING`，根据执行结果写 `SUSPENDED / DONE / FAILED`；失败重试时回到 `QUEUED / RETRY_QUEUED`。
- `MessageHandler`：返回 `TaskStatus` 和 `TaskStep`，不再返回字符串状态。
- `DraftService`：主人 `y/e` 审批后先进入 `RESUMED / SENDING`，发送成功后进入 `DONE / COMPLETED`；`n` 进入 `FAILED`。
- `LongTaskEngine`：已同步为正式状态机，但当前没有生产调用入口；只作为未使用的遗留兼容代码保留，不参与微信入口、Agent 调度或定时任务。
- `personaos.sql`：新增 `task_snapshot` 与 `task_state_transition` 表和索引。

## 为什么这么写

改之前，任务状态存储在 Redis，且状态值是散落在多个类里的字符串。这有三个问题：

1. Redis 快照有 TTL，不能承担断点恢复的可靠存储职责。
2. 字符串状态没有编译期约束，容易拼错或写出非法状态。
3. 没有状态流转历史，后续无法做失败复盘、审计和进化引擎反馈回流。

改之后，Redis 只做队列，PostgreSQL 做任务状态事实源：

- `task_snapshot` 用于快速读取当前状态。
- `task_state_transition` 用于审计完整流转历史。
- `TaskTransitionPolicy` 集中约束状态机，避免绕过审批或重复执行。

这个设计参考了几个成熟方向：

- Temporal 的 Durable Execution 思路：工作流状态必须可恢复，不能只存在进程内存。
- JobRunr 的后台任务状态模型：任务状态和执行历史应可查询、可追踪。
- DBOS 的轻量路线：用 PostgreSQL 承载持久化执行状态，避免过早引入重型调度系统。
- Spring Statemachine 的状态持久化思想：状态机状态需要集中持久化，而不是散落在业务逻辑里。

## 当前运行时决策

当前 PersonaOS 不启用 LangGraph4j。

断点续跑和任务恢复由项目自研运行时负责：

- `TaskQueue`：负责入队和 Redis 快路唤醒。
- `TaskWorker`：负责领取任务、执行 Agent、写运行结果。
- `TaskDispatcher`：负责从 PostgreSQL 恢复 READY/RUNNING 任务。
- `TaskSnapshotStore`：负责生命周期状态和 lease。
- `TaskCheckpointStore`：负责 Agent 内部业务断点。
- `task_snapshot`、`task_run`、`task_event`、`task_checkpoint`：共同组成当前事实源。

LangGraph4j 依赖已在 `pom.xml` 中注释，仅作为未来复杂图编排的候选方案保留记录。
后续是否接入以 ADR 为准：

- [ADR: Runtime LangGraph4j Decision](../../adr/2026-07-05-runtime-langgraph4j-decision.md)

## 状态流转规则

当前允许的状态流转如下：

```mermaid
stateDiagram-v2
    [*] --> QUEUED
    QUEUED --> RUNNING
    RUNNING --> QUEUED: retry
    RUNNING --> SUSPENDED: risk or draft approval
    RUNNING --> DONE
    RUNNING --> FAILED
    SUSPENDED --> RESUMED: owner y/e
    SUSPENDED --> FAILED: owner n or timeout
    RESUMED --> SUSPENDED
    RESUMED --> DONE
    RESUMED --> FAILED
    DONE --> [*]
    FAILED --> [*]
```

关键约束：

- 首次状态必须是 `QUEUED`。
- `DONE` 和 `FAILED` 是终态，不允许再次进入 `RUNNING`。
- 主人审批通过不是直接 `DONE`，而是先 `SUSPENDED -> RESUMED -> DONE`，这样数据库能看到人工恢复动作。
- 任务失败但还可重试时走 `RUNNING -> QUEUED`，最终失败才走 `RUNNING -> FAILED`。

## 数据库表

`task_snapshot` 是当前状态表：

- `task_id`：任务 ID，主键。
- `task_type`：任务类型，例如 `SOCIAL_REPLY`。
- `status`：生命周期状态。
- `current_step`：业务步骤。
- `draft_id`：审批草稿 ID，用于宕机后找回审批现场。
- `error_message`：最近一次错误或挂起原因。

`task_state_transition` 是流转日志表：

- `from_status`：流转前状态，首次创建时为空。
- `to_status`：流转后状态。
- `to_step`：流转后的业务步骤。
- `reason`：挂起、失败、重试或人工操作原因。
- `operator`：当前默认 `SYSTEM`，后续可扩展为 `OWNER / WORKER / SCHEDULER`。

## 改之后的效果

普通社交回复链路：

```text
POST /api/wechat/message
-> Redis 入队
-> task_snapshot: QUEUED / QUEUED
-> Worker 领取
-> RUNNING / RUNNING
-> 生成草稿
-> SUSPENDED / AWAITING_APPROVAL
-> 主人 y/e
-> RESUMED / SENDING
-> DONE / COMPLETED
```

金融或危险操作链路：

```text
RUNNING / RUNNING
-> 认知规则命中风险
-> SUSPENDED / RISK_REVIEW
```

拒绝草稿链路：

```text
SUSPENDED / AWAITING_APPROVAL
-> 主人 n
-> FAILED / FAILED
```

## 测试覆盖

新增和调整的测试覆盖：

- 初始 `QUEUED` 快照写入。
- 快照更新时写入 transition 日志。
- 禁止 `DONE -> RUNNING` 非法流转。
- Worker 正常任务进入 `SUSPENDED / AWAITING_APPROVAL`。
- Worker 风险任务进入 `SUSPENDED / RISK_REVIEW`。
- 主人 `y/e` 审批进入 `RESUMED -> DONE`。
- 主人 `n` 拒绝进入 `FAILED`。
- PostgreSQL/Testcontainers 集成测试验证 READY 并发 claim 只有一个 worker 成功。
- PostgreSQL/Testcontainers 集成测试验证 RUNNING 租约过期后可回收到 READY。
- PostgreSQL/Testcontainers 集成测试验证 `task_checkpoint` 断点可被新 Store 实例读回。

验证命令：

```bash
mvn test
```

## 后续建议

下一阶段可以继续做三件事：

1. 增加控制台查询接口：按 `status`、`task_type`、`updated_at` 查询任务。
2. 增加超时扫描器：长期停留在 `SUSPENDED` 的任务自动提醒或标记超时。
3. 把 `task_state_transition` 接入模块 8 进化引擎，失败任务自动生成候选规则和复盘报告。

## 参考资料

- Temporal Workflows: https://docs.temporal.io/workflows
- Spring Statemachine Reference: https://docs.spring.io/spring-statemachine/docs/current/reference/
- JobRunr Documentation: https://www.jobrunr.io/en/documentation/
- DBOS Documentation: https://docs.dbos.dev/
