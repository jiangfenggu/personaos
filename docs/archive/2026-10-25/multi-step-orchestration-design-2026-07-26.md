> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# 多步编排模块设计（2026-07-26）

## 0. 定位与约束

这是 2026-07-25 架构评审 Candidate 02 的落地设计：在 runtime lifecycle seam 之上建立
真正的多步编排模块，替代已废弃的 `LongTaskEngine`。

**约束（沿用 2026-07-05 ADR）**：不引入 LangGraph4j。自研范围限定为线性/简单分支的步骤链；
只有出现"稳定节点超过 6 个、跨 Agent 图、复杂循环"时才重开 ADR。

**现状回顾**：
- 唯一的多步实现是内容 lane：`ContentPipelineService` 用 if 链硬编码
  脚本 → 视频审批 → 发布审批 三步，靠 `task_checkpoint`（`UNIQUE(task_id, step_key)`）恢复。
- `ContentToolApprovalListener` 审批回写只落 piece 状态 + checkpoint，**不把 SUSPENDED
  任务推回 READY**——审批通过后流程停摆，需主人手动再触发。
- `ProceduralMemoryService.findBestPath` / PROCEDURAL_PATH 路径没有活的消费者。

## 1. 目标能力（评审的六格）

| 能力 | 本设计的承载 |
|---|---|
| plan state | `task_plan` 表：一个任务一份持久化步骤计划 |
| dependencies | 一期只做线性序（step_order），依赖表留二期 |
| step output | `task_plan_step.output_json`：上一步输出注入下一步输入 |
| retry policy | 每步独立 `max_retries`，区别于任务级全局 3 次 |
| approval resume | 审批决策事件 → 任务 RESUMED → 重新入队自动续跑 |
| aggregate state | 计划状态由步骤状态推导（RUNNING/SUSPENDED/DONE/FAILED） |

## 2. 数据模型（新增 Flyway V17）

```sql
-- 任务的持久化执行计划（一个任务至多一份）
CREATE TABLE task_plan (
    id BIGSERIAL PRIMARY KEY,
    task_id VARCHAR(64) NOT NULL UNIQUE,
    plan_source VARCHAR(32) NOT NULL DEFAULT 'STATIC',  -- STATIC/PROCEDURAL_MEMORY/AI
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',       -- ACTIVE/DONE/FAILED/CANCELLED
    created_at TIMESTAMP NOT NULL DEFAULT now(),
    updated_at TIMESTAMP NOT NULL DEFAULT now()
);

-- 计划中的步骤（一期线性：按 step_order 依次执行）
CREATE TABLE task_plan_step (
    id BIGSERIAL PRIMARY KEY,
    plan_id BIGINT NOT NULL REFERENCES task_plan(id),
    step_order INT NOT NULL,
    step_key VARCHAR(64) NOT NULL,        -- 与 task_checkpoint.step_key 同名对齐
    step_type VARCHAR(32) NOT NULL,       -- AI_CALL/TOOL_CALL/APPROVAL_GATE/INTERNAL
    input_json JSONB,                     -- 模板 + 上一步输出注入
    output_json JSONB,                    -- 步骤完成后回填
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
        -- PENDING/RUNNING/SUSPENDED/DONE/FAILED/SKIPPED
    retry_count INT NOT NULL DEFAULT 0,
    max_retries INT NOT NULL DEFAULT 1,
    pending_ref VARCHAR(64),              -- APPROVAL_GATE 挂起时关联 pending_tool_call.id / draft_id
    error_message TEXT,
    updated_at TIMESTAMP NOT NULL DEFAULT now(),
    UNIQUE(plan_id, step_order),
    UNIQUE(plan_id, step_key)
);
CREATE INDEX idx_task_plan_step_pending_ref ON task_plan_step(pending_ref);
```

设计取舍：
- **不复用 task_checkpoint**：checkpoint 是"执行到哪了"的断点流水，plan 是"要做什么"的
  预先声明。两者语义不同；checkpoint 保留为兼容层，编排器同时写两边，二期收敛。
- `pending_ref` 建索引——这是审批事件回流找步骤的关联键（吸取 content_piece 的
  pending_id 无索引教训）。

## 3. 核心组件

```
TaskWorker ── dispatch ──> PlanExecutor（新，@Component）
                              │  supports(ctx): ctx.taskType 在编排注册表中
                              │
                              ├─ PlanStore（新）：plan/step 的唯一写入口，@Transactional
                              │    ├─ createPlan(taskId, steps)      计划 + 步骤一个事务落库
                              │    ├─ claimStep(stepId)              条件 UPDATE PENDING→RUNNING
                              │    ├─ completeStep(stepId, output)   DONE + output 回填
                              │    ├─ suspendStep(stepId, pendingRef)
                              │    └─ failStep / resetForRetry
                              │
                              ├─ StepRunner SPI（新接口）：
                              │    AiCallStepRunner / ToolCallStepRunner /
                              │    ApprovalGateStepRunner / InternalStepRunner
                              │
                              └─ PlanDefinitionRegistry（新）：
                                   taskType → 静态步骤模板（一期硬编码注册，
                                   二期接 ProceduralMemoryService.findBestPath）
```

### 执行循环（PlanExecutor.run）

1. `PlanStore.findOrCreate(taskId)`——无计划则按 `PlanDefinitionRegistry` 生成并落库
   （幂等：task_id 唯一约束，重复创建直接读回）。
2. 取第一个非终态步骤：
   - `PENDING` → `claimStep` 条件占位 → 找到匹配的 `StepRunner` 执行 →
     成功 `completeStep`，把 output 合并进下一步 input；失败按步骤级
     `retry_count < max_retries` 决定 `resetForRetry` 或 `failStep`。
   - `SUSPENDED` → 返回 `AgentRunResult.suspended(...)`，任务停在 SUSPENDED 等事件。
3. 所有步骤 DONE → 计划 DONE → 返回 done；任一步骤 FAILED（重试耗尽）→ 计划 FAILED。

**关键不变量**（与 runtime lifecycle 修复对齐）：
- 步骤状态变更全部走 `PlanStore` 条件 UPDATE + `@Transactional`，
  与 `TaskSnapshotStore` 同一套"单写入口 + 事务"纪律。
- 步骤执行外部副作用前必须先占位 RUNNING（防重跑重复执行）；恢复重跑时
  跳过已 DONE 的步骤——这是对 W4 失败窗（副作用后崩溃）的编排层答案。

## 4. 审批后自动续跑（approval resume）

这是当前断裂最严重的一环，同时修复 Candidate 03(d) 的遗留：

```
ToolApprovalService.publishDecision
   └─> ToolApprovalDecisionEvent
          ├─ ContentToolApprovalListener（现有，保留兼容）
          └─ PlanApprovalListener（新）
                ├─ 按 pending_ref 找 SUSPENDED 步骤
                ├─ 批准成功：completeStep(output=工具结果)
                ├─ 拒绝/失败：failStep
                └─ TaskSnapshotStore.updateStatus(taskId, RESUMED)
                     + TaskQueue 重新入队（复用 DB 先行 + Redis 唤醒的顺序约定）
```

事件可靠性补强（两层，避免一步跳到重型 outbox）：
1. **对账兜底（一期必做）**：新增定时任务 `PlanReconcileJob`（每 5 分钟），扫描
   "步骤 SUSPENDED 但关联 pending_tool_call 已终态"的孤儿步骤，补触发续跑。
   事件丢了最多延迟一个对账周期，不再永久停摆。
2. **outbox（二期）**：若对账日志显示丢事件频繁，再把 `publishDecision` 改为
   事务内写 outbox 表 + 后台投递。

## 5. 迁移路径

| 阶段 | 内容 | 状态 |
|---|---|---|
| M1 | V17 迁移 + PlanStore + PlanExecutor + StepRunner SPI + 静态注册表；用一个新任务类型（RESEARCH_PIPELINE）试点，不动内容 lane | **已完成（2026-07-26）**：`orchestration` 包落地，试点入口 `POST /api/research/pipeline`；InternalStepRunner（复盘聚合）+ AiCallStepRunner（AI 提炼），输出经 `prev` 键传递；步骤重试经 `PlanStepRetryException` 抛回任务级 requeue 驱动 |
| M2 | PlanApprovalListener + PlanReconcileJob，打通审批自动续跑 | 待实施 |
| M3 | 内容 lane 迁移到 PlanExecutor（if 链 → 步骤模板），ContentToolApprovalListener 退役 | 待实施 |
| M4 | 接 ProceduralMemoryService.findBestPath 作为 plan_source=PROCEDURAL_MEMORY，学习闭环开始消费 | 待实施 |
| — | 删除 LongTaskEngine（M3 后无参照价值） | 待实施 |

### M1 实施笔记（偏离设计处）

- `ToolCallStepRunner` / `ApprovalGateStepRunner` 未在 M1 落地——试点流水线用不到，
  留到 M2 与审批续跑一起实现（避免没有消费者的空壳类）。
- 步骤失败且预算未耗尽时，PlanExecutor 抛 `PlanStepRetryException` 借用任务级
  requeue（最多 3 次）驱动下一轮——步骤级 max_retries 与任务级重试预算是双重上限，
  实际重试次数取两者交集。
- RUNNING 遗留步骤（占位后崩溃）恢复时不重新占位直接重跑；因此 M1 阶段的
  StepRunner 必须无外部写副作用或自幂等（试点两步均满足）。接入 TOOL_CALL 前
  必须先解决这一点（例如执行前置 pending_ref 幂等键）。

## 6. Deletion test（评审要求的自检）

删除该模块后，计划不变量（步骤只执行一次、output 传递、审批续跑、步骤级重试）会重新散落到
各 AgentWorker 的 if 链和监听器里——内容 lane 现状就是反例。模块持有这些不变量而非转发调用，
depth 成立。

## 7. 一期明确不做

- 步骤间并行 / DAG 依赖（依赖表二期再加）
- 跨任务依赖（task_snapshot 注释里提的依赖表是另一层，不混入）
- AI 动态生成计划（plan_source=AI 仅预留枚举）
- LangGraph4j（触发条件见 ADR）
