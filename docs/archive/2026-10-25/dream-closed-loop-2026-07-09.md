> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# 做梦机制闭环实现说明

> 日期：2026-07-09
> 范围：把做梦机制从"只写不读的巡检日志生成器"补齐为真实学习闭环。
> 状态：已实现（编译通过 + 单元测试通过，全量 257 tests / 0 failures / 1 skipped）。
> 背景：本次实现对应 `unimplemented-and-degraded-features-2026-07-08.md` 第四节"做梦机制专项分析"里排第一的改进建议（4.5 第 1、2 条）。

## 1. 这次解决的核心问题

做梦机制之前的病不在代码质量，而在**闭环断裂**：

- `DreamEngine` 生成的每条洞察都带 `proposedAction`（建议动作），但**全代码库无人消费它**。洞察落库 `PENDING_REVIEW` 后就停在那，主人批准也只是把状态改成 `APPROVED`，什么都不会发生。
- 做梦**只从失败学**（failedRuns / rejected / gatewayFailures），完全不看成功经验，谈不上系统说明承诺的"从成功任务提炼 SOP"。

本次补齐这两条：**接通"洞察 → 动作"消费链**，并**新增从成功经验生成候选**。

## 2. 设计边界（关键）

自动执行动作触及安全敏感区，因此定下一条硬边界：

> **只有安全、可逆、幂等的动作才允许自动执行；其余一律降级为 `hypothesis_rule` 候选，交回主人二次确认。**

这与项目既有的"任何变更推送主人确认、支持回滚"安全哲学一致，也和记忆进化引擎的假设规则走同一个确认入口。

## 3. 本次改动清单

### 3.1 从成功经验学

- `DreamInput`：新增字段 `successfulRuns`（位置 4，紧跟 `failedRuns`）。
- `DreamInputCollector`：新增 `successfulRuns(from, to)` 查询，取 `task_run.outcome = SUCCESS` 的窗口记录。
- `DreamEngine`：新增规则 `taskSuccessPatterns()` —— 同一 Agent 在窗口内成功次数 ≥ `SUCCESS_THRESHOLD`（默认 3）时，生成一条 `TASK_SUCCESS_PATTERN` 洞察，作为"这类任务稳定成功、值得沉淀 SOP"的信号。
- `DreamInsightType`：新增枚举 `TASK_SUCCESS_PATTERN`。

### 3.2 接通洞察 → 动作（核心）

新增 `DreamActionExecutor`：

| proposedAction.action | 处理方式 | 理由 |
|---|---|---|
| `review_pending_draft` | **自动执行** `DraftService.compensateExpiredDrafts()` | 只补偿已过期待审草稿，不发消息、不改内容，天然幂等可逆 |
| 其余全部 | **转 `hypothesis_rule` 候选**（`DREAM_INSIGHT` 类型，`PENDING_REVIEW`） | 不属于可安全自动执行范围，交回主人确认 |

执行结果用 `ActionResult` 表达：`AUTO_EXECUTED` / `CANDIDATE_CREATED` / `NOOP` / `FAILED`。

**失败隔离**：动作执行失败不回滚洞察的审批状态——洞察确实已被批准，动作结果单独回传，可重试。

### 3.3 approve 接通执行器

- `DreamInsightService.approve()` 从"只改审核状态"变为"改状态 + 消费 proposedAction"，返回新的 `ApproveResult(insight, actionResult)`。
- 控制台/接口调用批准后，能一次看到"审核状态已变"和"系统实际做了什么"（自动补偿了几条草稿 / 转成了哪条候选规则）。

## 4. 闭环前后对比

**改动前：**

```
DreamEngine 生成洞察 → 落库 PENDING_REVIEW → 主人批准 → 状态变 APPROVED → 结束（proposedAction 死信）
```

**改动后：**

```
DreamEngine 生成洞察（含成功模式）→ 落库 PENDING_REVIEW → 主人批准
   ├─ 安全可逆动作 → 自动执行（当前：过期草稿补偿）
   └─ 其余动作     → 转 hypothesis_rule 候选 → 主人在治理台二次确认
```

## 5. 测试

新增/更新：

- `DreamActionExecutorTest`（新增）：安全动作自动执行、其余转候选、异常隔离、空洞察 NOOP。
- `DreamEngineTest`：补 `successRun` 数据与 `TASK_SUCCESS_PATTERN` 断言。
- `DreamInsightServiceTest`：`approve()` 现在返回 `ApproveResult` 且消费动作。
- `DreamControllerTest` / `DailyReviewServiceTest`：适配 `DreamInput` 新字段和 `approve()` 新返回类型。

全量：`mvn test` → **257 passed / 0 failed / 1 skipped**（跳过的是需 Docker 的 Postgres 集成测试）。

## 6. 本次刻意没做（诚实边界）

- **只编译 + 单测验证，未端到端启动**（需真实 PG/Redis）。
- **自动执行白名单只有一个动作**（草稿补偿）。这是保守选择：其余动作（画像复查、网关检查）都走候选而非自动。以后确认哪些动作足够安全，再逐个加入白名单。
- **候选"确认后生效"链路仍未做**：做梦转出的 `hypothesis_rule` 候选，和记忆进化产出的候选一样，确认后如何注入认知规则引擎（easy-rules）仍是空的。这是做梦 / 假设规则 / 价值评分三处共同的"最后一公里"，留待后续统一实现。

## 7. 与记忆进化的分工

现在两套夜间任务分工明确，且共用同一个候选确认入口：

| 夜间任务 | 类 | 职责 | 产出 |
|---|---|---|---|
| 做梦 | `NightlyDreamJob`（03:30）| 运维健康巡检 + 成功经验提炼 | `dream_insight`；批准后自动执行或转 `hypothesis_rule` |
| 记忆进化 | `MemoryEvolutionJob`（04:00）| 记忆新陈代谢（合并/遗忘）+ 事实规则提炼 | 改 `memory_item` + `hypothesis_rule` |

两者产出的 `hypothesis_rule` 候选走同一个治理确认接口，边界清晰、不再割裂。
