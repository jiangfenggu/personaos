> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# Runtime Audit 与草稿过期补偿实施说明

日期：2026-06-06

## 本次完成内容

本次按项目设计文档中的“草稿审批补偿”和“运行时内核补齐”继续推进，完成了三类基础能力。

### 1. 草稿生命周期补齐

修改文件：

- `src/main/java/com/personaos/model/pojo/wechat/DraftMessage.java`
- `src/main/java/com/personaos/wechat/service/DraftService.java`
- `src/test/java/com/personaos/wechat/service/DraftServiceTest.java`

新增草稿元数据：

- `expiresAt`：草稿过期时间。
- `approvedAt`：主人确认通过时间。
- `handledAt`：草稿被处理时间。

草稿状态现在明确区分：

- `PENDING`
- `SENT`
- `EDITED_AND_SENT`
- `REJECTED`
- `EXPIRED`

`DraftService` 新增 `compensateExpiredDrafts()`，它会扫描数据库里仍处于
`SUSPENDED / AWAITING_APPROVAL` 且带有 `draftId` 的任务。如果 Redis 中对应的
`draft:{draftId}` 已不存在，或 Redis 中的草稿仍存在但 `expiresAt` 已到期，就把任务推进到
`FAILED / FAILED`，原因写入 `draft expired: {draftId}`。

### 2. 任务事件审计

新增文件：

- `src/main/java/com/personaos/runtime/TaskEvent.java`
- `src/main/java/com/personaos/runtime/TaskEventMapper.java`
- `src/main/java/com/personaos/runtime/TaskEventStore.java`

接入文件：

- `src/main/java/com/personaos/runtime/TaskSnapshotStore.java`
- `src/main/java/com/personaos/wechat/service/DraftService.java`

效果：

- 所有任务状态流转会追加结构化 `task_event`。
- 草稿创建、通过、拒绝、过期会写入事件。
- 网关发送失败会写入 `gateway_send_failed`，载荷包含 `channel`、`requestId`、
  `statusCode`、`retryable` 和错误摘要。

### 3. 任务运行记录

新增文件：

- `src/main/java/com/personaos/runtime/TaskRun.java`
- `src/main/java/com/personaos/runtime/TaskRunMapper.java`
- `src/main/java/com/personaos/runtime/TaskRunStore.java`

接入文件：

- `src/main/java/com/personaos/runtime/TaskWorker.java`
- `src/test/java/com/personaos/runtime/TaskWorkerTest.java`

效果：

- Worker 每次确认任务为 `READY` 并进入执行后，会创建一条 `task_run`。
- run 中记录 `agentName`、`attempt`、开始时间、结束时间、outcome 和错误信息。
- outcome 先支持 `SUCCESS`、`FAILED`、`SUSPENDED`、`REQUEUED`、`SKIPPED`。

## 数据库变更

新增 SQL 文件：

- `src/main/sql/personaos-runtime-audit.sql`

因为项目当前还没有 Flyway，本次没有强行改造迁移体系。新环境初始化时先执行
`src/main/sql/personaos.sql`，再执行 `src/main/sql/personaos-runtime-audit.sql`。

新增表：

- `task_run`
- `task_event`

## 之后的效果

完成后，PersonaOS 的运行时内核多了两类事实来源：

- `task_run` 回答“这次由哪个 Agent 跑、是第几次尝试、怎么结束”。
- `task_event` 回答“任务生命周期、草稿审批、网关失败发生过什么”。

草稿过期后，任务不会长期卡在 `SUSPENDED / AWAITING_APPROVAL`。定时补偿会把已经丢失
Redis 草稿现场的任务转成失败，并留下事件记录，便于控制台和后续复盘。

## 验证结果

已执行：

```powershell
mvn test
```

结果：

```text
Tests run: 36, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## 下一步建议

1. 引入 Flyway，把 `personaos.sql` 和 `personaos-runtime-audit.sql` 整理成正式迁移。
2. 增加 `/api/tasks/{id}/runs` 和 `/api/tasks/{id}/events` 查询接口，先服务控制台。
3. 给 Telegram / 飞书补最小 `MessageChannel` 适配器骨架，用 fake client 测通通道注册和路由。
4. 再推进记忆系统拆分，先定义 `MemoryType` 和写入策略，避免社交语气污染程序记忆。

## Git 提交描述

```text
feat(runtime): add task audit runs and draft expiration compensation

- add task_run and task_event runtime audit models and stores
- record task lifecycle events from TaskSnapshotStore
- create and finish task_run records in TaskWorker
- extend draft metadata with expiry and handled timestamps
- compensate expired Redis drafts that leave tasks awaiting approval
- add runtime audit SQL and focused unit tests
```
