> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# 执行入口补齐 + 后续路线图

> 日期：2026-07-10
> 范围：记录"Execution 入队入口"这轮改动，并把复杂任务执行链路的后续事项按优先级、背景、方案展开。
> 配套：现状全景见 `execution-chain-audit-2026-07-10.md`；本文聚焦"这轮做了什么 + 接下来做什么"。

---

## 一、背景：为什么做这轮

### 1.1 系统承诺 vs 现状

系统说明承诺 PersonaOS 能处理"复杂多步任务"（内容生产、数据分析、多步执行等）：把一个目标拆成多步、按计划推进、支持断点续跑。

实际代码的执行链路**骨架基本齐全，但缺一个"大脑"，且有一个 Agent 悬空**：

| 组件 | 状态 |
|---|---|
| `TaskQueue` / `TaskDispatcher` / `TaskWorker` | ✅ 队列、分发、执行运行时齐全 |
| `ContentAgentWorker`（内容） | ✅ 真实现，有入队入口（ContentController） |
| `ResearchAgentWorker`（研究） | ✅ 真实现，有入队入口（DailyResearchJob 定时） |
| `ExecutionAgentWorker`（执行） | ✅ 真实现，但**此前全仓无入队入口** ← 本轮修复 |
| `LongTaskEngine`（多步编排大脑） | ❌ **空壳**，多步编排尚未实现 |

### 1.2 本轮要解决的具体问题

`ExecutionAgentWorker` 已完整实现（解析载荷 → 调 MCP 工具 → 按结果映射任务状态），但**全仓没有任何代码创建 `EXECUTION_TOOL_CALL` 任务**。后果：这个 Agent 只能被单元测试触发，线上永远不会运行——是一个"写好了却没有开关"的悬空能力。

选择先补这个入口的理由：小、稳、可测、立刻兑现一个已完成但悬空的能力，并为将来 `LongTaskEngine` 调用单步 Agent 探路。

---

## 二、这轮的改动

### 2.1 新增 `ExecutionController`

- 路径：`src/main/java/com/personaos/execution/ExecutionController.java`
- 端点：`POST /api/execution/tool-call`
- 请求体：`{"toolName": "xxx", "arguments": {...}}`（arguments 可选）
- 行为：受管理员令牌保护 → 校验参数 → 用 Jackson 安全构造载荷 → `taskQueue.submitSystemTask(EXECUTION_TOOL_CALL, payload, 5)` 入队
- 返回：`{"taskId": "...", "status": "QUEUED", "toolName": "..."}`

### 2.2 安全边界（关键）

本入口**只负责入队，不直接执行工具**。实际工具调用仍由 `ExecutionAgentWorker → McpToolService → ToolGuard` 完成风险裁决、审批、审计。controller 不绕过任何安全环节。

输入校验：缺 toolName → 400；arguments 非 JSON 对象 → 400；payload 超 8000 字符 → 400（与 ExecutionAgentWorker 上限一致，避免入队后才被拒）。用 Jackson `ObjectMapper` 构造载荷，不手工拼 JSON（防注入）。

### 2.3 测试

- `ExecutionControllerTest`：4 条路径（鉴权拦截不入队 / 缺 toolName 400 / arguments 非对象 400 / 正常入队）
- 全量回归：276 通过 / 0 失败 / 1 跳过（Docker 集成测试）

---

## 三、后续事项（按优先级）

### 3.1 【最高】LongTaskEngine 多步编排大脑

**背景**：这是整个执行链路唯一的核心缺口，也是系统说明"复杂任务"的关键。当前 `LongTaskEngine` 是空壳（其注释自述"多步编排尚未实现"）。每个 Agent 只能干一步，没有东西把多步串成"计划 → 分步执行 → 汇总"的复杂任务。

**它悬空导致的连锁**：之前做的 `findBestPath(taskType, goalSummary)` 语义匹配（复用多步经验路径）没有调用方，正是因为会用它的多步编排大脑不存在。多个能力都指向这同一个缺口。

**要设计的难点**：
1. 任务如何拆步——计划从哪来？LM 生成还是模板驱动？
2. 步骤间如何传递数据（上一步输出 → 下一步输入）
3. 某一步失败，整条链如何处理（中止 / 跳过 / 重试）
4. 如何与现有 `TaskSnapshotStore` 断点续跑对接
5. 步骤编排状态如何持久化（新表还是复用 task_checkpoint）

**前置依赖**：多步编排的"计划"环节通常需要 LLM 参与（把目标拆成步骤），而部分 AI 能力仍是降级态。

**建议**：单独用一轮或几轮做设计方案（先出设计给主人审，不急着写代码），不要顺手做。这是项目里最大的一块硬骨头。

### 3.2 【中】前端接入执行入口 + 待审工具操作

**背景**（来自 remaining-gaps 报告）：
- 前端能拉 `/api/mcp/pending` 看待审工具，但**没接 `/api/mcp/approve` 和 `/reject`**——控制台看得到、点不了。
- 本轮新增的 `/api/execution/tool-call` 也还没有前端入口。

**要做**：前端加"发起工具调用"表单 + "待审工具批准/拒绝"按钮，让执行链路在界面上可操作。

### 3.3 【中】假设规则候选前端可视

**背景**：记忆进化和做梦转出的 `hypothesis_rule` 候选，后端 `/api/memory/hypotheses` 端点已就绪，但前端一个调用都没有——候选生成了却在界面上看不到、确认不了。闭环在后端接通，断在 UI。

### 3.4 【低】依赖真实环境的项（做了也是空转，除非先补环境）

- RAG 真实 embedding（需 ollama/pgvector）
- 内容 MCP 真实 server（当前只有 local-video:// 占位）
- Telegram/飞书入站 webhook（当前只能发不能收）
- 价值评分权重调优（需真实消息样本，不是纯代码活）

---

## 四、贯穿性判断

执行链路的现状可以一句话概括：**手齐全，缺大脑**。

- "手"（单步 Agent：Content/Execution/Research）都已实现且现在都能被触发。
- "大脑"（LongTaskEngine 多步编排）是空的。
- 之前几轮做的记忆进化、做梦闭环、规则生效、语义匹配，很多是给"大脑"准备的能力——大脑不建，它们部分悬空。

因此下一个真正的价值拐点是 **LongTaskEngine 的设计与落地**。在那之前的所有工作都是"把周边能力补齐、等大脑来用"。

---

## 五、环境风险提示（重要）

本节记录的是当时观察到的文件工具异常，属于历史环境背景，不是当前开发门禁。若同类异常再次发生，应针对受影响文件做读回和构建诊断。

本轮 `DreamInputCollector` 的 `Slf4j` import 就出现过"修好→编译过→又回退→再修"的情况。

当前正确性检查按改动风险选择，见根目录 `AGENTS.md`。提交由用户授权和任务需要决定，不是每轮的必需步骤。
