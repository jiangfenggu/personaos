> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 复杂任务执行链路审计报告

> 日期：2026-07-10
> 范围：对照系统说明"长任务引擎 / 复杂任务多步执行"的承诺，核对 `C:\projects\personaos\src\main\java` 真实代码（agent / runtime / content 三个 package）。
> 方法：用 `cat`/`awk` 直接读磁盘字节（本环境 Read/grep 显示会失真），不依赖旧文档结论。
> 关联文档：[unimplemented-and-degraded-features-2026-07-08.md](unimplemented-and-degraded-features-2026-07-08.md)（九模块差距）、[dream-closed-loop-2026-07-09.md](dream-closed-loop-2026-07-09.md)、[dream-vs-memory-evolution-boundary-2026-07-09.md](dream-vs-memory-evolution-boundary-2026-07-09.md)。

---

## 〇、一句话结论

**执行链路的"手"齐全、"大脑"是空的。** 五个单步 Agent 都是真实现、能跑，运行时（队列/调度/断点续跑）也齐全；唯一缺的是把多步串起来的编排器 `LongTaskEngine`——它目前是一个明确标注的占位空类。这也正好解释了近几轮补的能力（语义经验召回、假设规则生效）为什么"没有活的调用方"：它们的消费者正是这个还没造的"大脑"。

> 更正说明：上一轮曾口头判断"复杂任务执行链路不存在"，此结论**错误**。实际读代码后确认链路骨架基本齐全，仅缺多步编排层。本报告以代码为准。

---

## 一、背景：这条链路应该是什么

系统说明承诺的"长任务引擎"：把一个复杂目标**拆成多步、按顺序推进、支持断点续跑、失败可恢复**。典型场景是内容变现链——

```
研究选题 → 写脚本 → 合成视频 → 发布 → 回收数据
```

——做完一步自动触发下一步，中途崩溃能从断点续跑，风险动作走审批。这是系统"产生可见价值"（模块 5 变现）的核心载体。

---

## 二、目前现状：逐组件核对（代码为准）

### 2.1 已经齐全、能跑的部分 ✅

| 组件 | 文件 | 真实状态 |
|---|---|---|
| 任务队列 | `runtime/TaskQueue.java` | ✅ `submitSystemTask(type, payload, priority)` 入队 |
| 任务分发 | `runtime/TaskDispatcher.java` | ✅ 按 taskType + 风险等级匹配 Agent |
| 任务执行 | `runtime/TaskWorker.java` | ✅ 领取、执行、状态回写 |
| 断点/快照 | `runtime/TaskSnapshotStore.java` | ✅ checkpoint、审批挂起恢复、lease 回收 |
| Agent 接口 | `agent/AgentWorker.java` | ✅ 统一 `descriptor()` + `run(context)` |

### 2.2 五个单步 Agent（都是真实现，非空壳）✅

| Agent | 任务类型 | 干什么 | 风险等级 |
|---|---|---|---|
| `SocialAgentWorker` | SOCIAL_REPLY | 社交回复 | — |
| `OwnerCommandAgentWorker` | OWNER_COMMAND | 主人命令 | — |
| `ResearchAgentWorker` | RESEARCH_DAILY_REVIEW | 每日复盘（只读） | L1 |
| `ContentAgentWorker` | CONTENT_PRODUCTION | 生成脚本→创建视频/发布审批 | L2 |
| `ExecutionAgentWorker` | EXECUTION_TOOL_CALL | 解析载荷→调 MCP 工具→按结果映射状态 | L1 |

`ExecutionAgentWorker` 状态映射保守且正确：只读工具成功即完成；写类工具被裁决待审批则挂起；策略拒绝/工具不存在/参数错误/执行失败则失败。所有工具调用强制过 ToolGuard。

### 2.3 入队入口（谁来触发任务）—— 有缺口 ⚠️

| 任务类型 | 入队入口 | 状态 |
|---|---|---|
| CONTENT_PRODUCTION | `content/ContentController.java`（HTTP） | ✅ 有 |
| RESEARCH_DAILY_REVIEW | `research/DailyResearchJob.java`（每天 07:00 定时） | ✅ 有 |
| EXECUTION_TOOL_CALL | **全仓无入队点** | ⚠️ Agent 写好了但没人创建这类任务，只能测试/手动触发 |

### 2.4 缺口核心：LongTaskEngine 是空壳 🔴

`runtime/LongTaskEngine.java` 全文实质为空，类注释原文：

> 长任务引擎占位。当前版本只保留类型入口和状态常量，**真正的多步编排（计划 → 分步执行 → 汇总）尚未实现**。复杂任务当前走单步 Agent，多步 DAG 编排是后续工作。

即：**没有任何组件负责"把多步串成一条链、按计划推进、一步完成触发下一步"。**

---

## 三、目前的问题：一句话讲清

- 每个 Agent 只能干**一步**（生成一个脚本 / 调一次工具 / 跑一次复盘）。
- 系统承诺的"复杂任务"是**多步自动串联**，但**串联的编排大脑 `LongTaskEngine` 是空的**。
- 于是有"手"无"脑"：单步能力齐全，却没有东西把它们编排成多步任务。

### 连带效应：解释了"悬空能力"

近几轮补的能力都因为同一个原因悬空——它们的消费者正是这个还没造的多步编排大脑：

| 悬空能力 | 本该谁来调用 |
|---|---|
| `findBestPath(taskType, goalSummary)` 语义经验召回 | 多步编排"取历史经验"环节 |
| `RuleActivationService` 提升的 PROCEDURAL_PATH 路径 | 多步编排复用成功路径 |
| `EXECUTION_TOOL_CALL` Agent（无入队入口） | 多步编排"执行一步工具"时创建子任务 |

**一切缺口都指向同一处：多步编排层不存在。**

---

## 四、当下要解决什么

分两个层次，优先级不同：

### 4.1 小缺口（低风险、可立即做）
`EXECUTION_TOOL_CALL` 无入队入口——Agent 已写好却无法被触发。补一个入队入口（HTTP 控制台端点，走 AdminHttpGuard），让这个已完成却悬空的执行 Agent 真正可用。

### 4.2 核心缺口（大工程、需专门规划）
`LongTaskEngine` 多步编排——这是让"复杂任务""变现链路""经验复用"全部真正跑起来的关键，但它是本项目最大的一块硬骨头，不是一轮能完成的。

---

## 五、应该从哪方面解决（建议路线）

**主张：先窄后宽，不要一头扎进 LongTaskEngine。**

### 第 1 步（推荐先做）：补 EXECUTION_TOOL_CALL 入队入口
- 工作量小、风险低、可测。
- 立刻兑现一个"写好却悬空"的能力。
- 为将来 LongTaskEngine 调用单步 Agent 探好路（先确认单步执行端到端能通）。

### 第 2 步：专门规划 LongTaskEngine（先出设计、不急写码）
需要先想清楚四件事，任何一件含糊都不该动手写：
1. **计划从哪来**：多步计划是 LM 生成，还是预定义模板？（LM 生成依赖当前仍降级的 AI 能力，是前置风险）
2. **步骤间怎么传数据**：上一步输出如何成为下一步输入。
3. **失败怎么办**：一步失败，整条链是中止、跳过、还是重试？如何与现有断点续跑对接。
4. **状态机边界**：多步任务的整体状态 vs 单步任务状态如何区分与聚合。

### 前置风险提示
- **多步计划环节通常要 LLM 参与**（拆解目标），而项目部分 AI 能力仍是降级态——这是 LongTaskEngine 的前置依赖。
- **历史环境记录**：本轮曾报告文件工具写入和读取异常。该记录不构成当前每步操作要求；若再次观察到写盘异常，再进行针对性的读回和构建诊断。日常流程遵循根目录 `AGENTS.md` 的风险验证矩阵。

---

## 六、决策点（待主人拍板）

1. **先补 EXECUTION_TOOL_CALL 入队入口**（小、稳、立刻见效）——推荐。
2. **直接规划 LongTaskEngine**（先出设计方案供审，不急写码）。
3. 先消化现状，暂不动手。
