> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# 做梦机制 与 记忆进化 分工边界

> 日期：2026-07-09
> 目的：两套夜间任务职责相近、容易混淆，本文明确各自边界，避免后续开发重复造轮子或把逻辑放错地方。

## 一句话区分

- **做梦（Dream）= 运维健康巡检 + 经验信号发现**：只读运行事实，产出"待办洞察"，不动记忆本身。
- **记忆进化（Memory Evolution）= 记忆新陈代谢**：直接改写长期记忆（合并、遗忘），产出候选规则。

两者都在夜间跑、都只生成"待主人确认"的候选、都不自动改变高风险状态——但**操作对象完全不同**。

## 两套任务对照

| 维度 | 做梦 | 记忆进化 |
|---|---|---|
| 调度类 | `NightlyDreamJob` | `MemoryEvolutionJob` |
| 默认时间 | 03:30 | 04:00（做梦之后） |
| 编排服务 | `DreamInsightService` | `MemoryEvolutionService` |
| 读什么 | task_run / draft_message / task_event / memory_recall_log（运行事实） | memory_item（记忆本体） |
| 改什么 | **不改记忆**，只写 `dream_insight`（待审洞察） | **改 memory_item**（标 SUPERSEDED / EXPIRED，软删除） |
| 产出 | 洞察 → 批准后由 `DreamActionExecutor` 消费 | 记忆状态变更 + `hypothesis_rule` 候选 + `memory_evolution_log` 审计 |
| 是否用 LLM | 否，纯确定性规则 | 否，确定性（相似度默认文本降级） |

## 为什么分成两套，而不是合并

1. **操作对象隔离**：做梦碰的是"系统跑得好不好"（运维面），记忆进化碰的是"记住的东西该不该留"（数据面）。混在一起会让一个夜间任务同时具备"只读巡检"和"改写数据"两种权限，扩大 blast radius。
2. **失败隔离**：记忆进化改数据、风险更高；做梦只读、风险低。分开跑，一个出错不拖累另一个。
3. **可独立开关与调度**：两者的启用开关、cron、参数各自独立。

## 汇合点：hypothesis_rule 候选走同一确认入口

虽然操作对象不同，两者产出的**候选规则统一进 `hypothesis_rule` 表**，走同一套确认→生效链路：

- 记忆进化产出：`FACT_PATTERN`（稳定事实）、`PROCEDURAL_PATH`（成功路径）
- 做梦产出：`DREAM_INSIGHT`（做梦跟进，批准洞察时由 `DreamActionExecutor` 转候选）
- 三类候选主人确认（`APPROVED`）后，由 `RuleActivationService` 按类型提升生效（详见 [dream-closed-loop-2026-07-09.md](dream-closed-loop-2026-07-09.md) 及 `RuleActivationService`）。

这保证了"自动发现 → 主人确认 → 真正生效"是**一条统一管道**，不因来源不同而分叉。

## 新增能力/规则时放哪一边

- 要发现"某类运行事实的模式"（失败、卡顿、拒绝、成功经验）→ 加到 **做梦**（`DreamEngine` 规则）。
- 要改变"记忆本身的留存/合并/提炼"→ 加到 **记忆进化**（`MemoryEvolutionService`）。
- 拿不准时问一句：**这条逻辑会不会直接改 memory_item？** 会 → 记忆进化；不会、只是读事实产出建议 → 做梦。
