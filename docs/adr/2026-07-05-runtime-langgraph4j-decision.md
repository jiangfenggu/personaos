# ADR: Runtime LangGraph4j Decision

日期：2026-07-05

## 状态

已接受。

## 背景

PersonaOS 的系统说明曾提到使用 LangGraph4j PostgresSaver 承担长任务断点续跑。
早期 `pom.xml` 也引入过 `langgraph4j-core` 和 `langgraph4j-postgres-saver`。

但当前代码的真实运行时已经形成自研闭环：

- `TaskQueue` 负责入队和 Redis 快路唤醒。
- `TaskWorker` 负责领取任务、执行 Agent、写运行结果。
- `TaskDispatcher` 负责从 PostgreSQL 恢复可领取任务。
- `TaskSnapshotStore` 负责生命周期状态、原子领取和 lease。
- `TaskCheckpointStore` 负责 Agent 内部业务断点。
- `task_snapshot`、`task_run`、`task_event`、`task_checkpoint` 共同承担当前事实源。

如果此时再接入 LangGraph4j，会让系统同时存在两套状态来源：

- PersonaOS 自研任务状态机。
- LangGraph4j 图状态和 PostgresSaver。

这会增加恢复、审批挂起、重试和控制台查询的边界复杂度。

## 决策

当前阶段不接入 LangGraph4j。

`pom.xml` 中的 LangGraph4j 依赖改为注释块，只保留依赖坐标和决策说明，不进入编译依赖。
当前断点续跑继续由 PersonaOS 自研运行时负责。

## 原因

选择自研运行时的原因：

- 当前代码已经围绕 `TaskWorker`、`TaskDispatcher`、`TaskSnapshotStore`、
  `TaskCheckpointStore` 完成主要闭环。
- 当前最紧急目标是让系统可启动、可联调、可验收，而不是引入新编排框架。
- 审批挂起、MCP 工具审批、内容 Agent 回写、控制台任务查询都已经接在现有状态表上。
- 删除未使用编译依赖能避免“文档说用了、代码没用”的误导。

不直接删除记录的原因：

- LangGraph4j 仍可能适合未来复杂 Agent 图编排。
- 保留依赖坐标和 ADR 可以让未来评估有清晰入口。

## 影响

短期影响：

- 后端构建不再解析 LangGraph4j 依赖。
- 当前断点续跑的权威实现是 `task_snapshot`、`task_run`、`task_event` 和
  `task_checkpoint`。
- 文档中不能再把 LangGraph4j 描述成当前已接入能力。

长期影响：

- 如果内容 Agent、研究 Agent、执行 Agent 未来出现复杂分支、循环、节点级恢复、
  跨 Agent 图编排需求，可以重新评估 LangGraph4j。
- 重新评估时必须先定义 LangGraph4j 和现有运行时的边界，不能让两套系统同时写同一类状态。

## 未来重新评估条件

满足以下任意条件时，可以重新打开该决策：

- 单个 Agent 的流程超过 6 个稳定业务节点，并且需要节点级恢复。
- 同一个任务需要多个 Agent 以图结构协作，而不是简单队列串行。
- 内容生产、研究复盘或执行任务出现复杂条件分支和循环。
- 控制台需要展示图节点级运行轨迹，而当前 `task_event` 时间线不足以表达。
- 自研 checkpoint 逻辑开始出现明显重复和难以维护的流程编排代码。

## 重新接入前必须完成

如果未来决定接入 LangGraph4j，需要先完成：

- 明确 `TaskSnapshotStore` 与 LangGraph4j graph state 的职责边界。
- 明确审批挂起和恢复由哪一层驱动。
- 明确 `task_checkpoint` 是否继续作为 Agent 级轻量断点。
- 补充 PostgreSQL/Testcontainers 集成测试。
- 补充一个真实端到端场景，例如内容生产：脚本生成 → 视频审批 → 发布审批 → 完成。

## 当前结论

当前继续使用 PersonaOS 自研运行时。

LangGraph4j 只作为未来候选，不作为当前实现依赖。
