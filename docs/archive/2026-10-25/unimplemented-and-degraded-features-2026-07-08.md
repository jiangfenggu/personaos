> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 未实现 / 降级实现 / 待优化能力报告

> 日期：2026-07-08
> 范围：对照 `系统说明.txt`（九模块目标态）与记忆/做梦设计文档，核对 `C:\projects\personaos\src\main\java` 真实代码。
> 方法：直接读源码，不依赖旧文档结论。区分三类：**完全未实现**、**降级/假实现**、**故意保守（可接受）**。
> 配套：本报告聚焦"差距 + 做梦机制分析"，正确性/安全缺陷见 `code-audit-2026-07-08.md`。

## 阅读方式

代码里几乎没有裸 `TODO`/`FIXME` 空方法——团队风格是"宁可保守实现，不留裸 TODO"。所以"没做完"分成两类，危害不同：

- **假实现**：链路能跑、测试能过，但不产生真实效果（最隐蔽，容易误以为完成）。
- **整块为零**：系统说明写了，代码里没有对应实现。

---

## 一、完全未实现（设计承诺，代码为零）

| # | 模块 | 系统说明承诺 | 代码现状 | 影响 |
|---|---|---|---|---|
| 1 | 模块3 运行时 | 常驻进程 7×24 持续运行，信息监控、关系温度追踪、崩溃自动重启 | 只有定时任务（`@Scheduled` cron），无常驻进程、无自动重启、无关系温度追踪 | 🔴 "7×24 替你感知"未落地 |
| 2 | 模块6 分级执行器 | L1/L2/L3 三个**独立进程**、Docker 沙箱隔离、被入侵只能用该级权限 | 只有 `ToolGuard` 策略层（风险判定+审批裁决），所有工具同一 JVM 运行，无沙箱、无进程隔离 | 🔴 安全隔离承诺未兑现 |
| 3 | 模块5 内容Agent | 真实视频生成 MCP + 多平台发布（抖音/B站/小红书） | 只有返回 `local-video://` 占位地址的本地验证 controller，无真实 MCP server | 🔴 "变现核心"产不出真实内容 |
| 4 | 模块5 研究Agent | 主动发现任务：关系温度下降主动提醒、发现机会主动通知 | 只有每日复盘（cron 07:00），无主动发现、无主动通知 | 🟡 只会被动跑，不会主动找事 |
| 5 | 模块8 记忆 | 知识图谱增强检索（按"关系"检索，如"和张三合作过且擅长后端的人"） | 无图谱关系检索，只有原子事实 + 画像投影 | 🟡 语义记忆停在事实层 |
| 6 | 模块8 记忆 | 主动式记忆（"你上次说过本周联系李四"） | 无 | 🟡 无主动提醒 |
| 7 | 模块9 基础设施 | MinIO 存媒体文件（视频、图片、PDF） | 无 MinIO 接入 | 🟡 无媒体存储 |
| 8 | 模块9 Token池 | Gemini Flash 免费层、Groq Llama3 免费层 两档路由 | Gemini provider 有，但**Groq 完全没有**；免费层策略未实现 | 🟢 路由骨架在，缺档位 |
| 9 | 通道 | Telegram/飞书双向 | 只有出站发送，**入站 webhook 没做**（代码注释明确"不处理 webhook 入站"） | 🟡 只能发不能收 |

---

## 二、降级 / 假实现（能跑，但不产生真实效果）

| # | 能力 | 假在哪里 | 证据 | 启用真实版需要 |
|---|---|---|---|---|
| 1 | RAG 语义检索 | 默认 `placeholder` embedding 是**确定性哈希，非语义** | `PlaceholderEmbeddingProvider.java`，`RagProperties` 默认 `provider=placeholder` | 配 ollama/openai embedding + 装 pgvector + 跑可选 DDL |
| 2 | ~~上下文压缩摘要器~~ ✅ 已解决（2026-07-09） | ~~`DEFAULT_SUMMARIZER` 返回写死的空 JSON~~ 已新增 `LlmContextSummarizer`（`ai` 包，调 `AiRouterService`），Spring 注入到 `ContextOptimizer`；默认关闭，失败/超时/兜底文本全回落空摘要 | `LlmContextSummarizer.java` | 已完成，启用置 `personaos.context.summarizer.enabled=true` |
| 3 | 认知阶段二价值评分 | 代码真实但**默认关闭**，权重从未用真实样本调过 | `MemoryProperties`/`ai.yml` 中 `value-scoring.enabled=false` | 打开开关 + 用真实消息样本调权重阈值 |
| 4 | 记忆相似合并的向量路径 | 默认走文本 bi-gram（能用），向量路径依赖第1条的真实 embedding | `MemorySimilarityCalculator`，默认 `use-vector=false` | 同第1条 |
| 5 | ~~假设规则"确认后生效"~~ ✅ 已解决（2026-07-09） | ~~确认后无生效链路~~ 已新增 `RuleActivationService`：`APPROVED` 时按类型提升（FACT→记忆置信度拉满+ownerConfirmed / PROCEDURAL→路径置信度提升 / DREAM→留痕），成功推进到 `ACTIVATED` | `RuleActivationService.java` | 已完成（迁移 V16 加 activated_at/activation_note） |
| 6 | ~~procedural_memory 经验复用~~ ✅ 已解决（2026-07-09） | ~~只按 taskType 精确匹配~~ 新增 `findBestPath(taskType, goalSummary)` 重载：同类型下取高置信成功路径，按 goalSummary 文本相似度（复用 `MemorySimilarityCalculator`）×置信度综合重排；相似度低于阈值回退置信度选择。作为复杂任务链路的 API 能力 | `ProceduralMemoryService.java` | 已完成（文本相似度版；语义版待真实 embedding） |
| 7 | EnvironmentProvider 天气/新闻 | 失败降级到"暂不可用"占位文案 | `EnvironmentProvider.java:344,401` | 接稳定数据源 |

---

## 三、故意保守（可接受，但要知道边界）

- **主体 ID 用"通道:外部ID"临时格式**，无统一联系人身份合并表（`MemorySubjectResolver.java:21`）。跨平台同一个人会被当成不同主体。
- **ReplacementCacheStore 用内存实现**，重启丢失（`InMemoryReplacementCacheStore`）。
- ~~**DreamInputCollector 用 `LIMIT 500` 硬上限**~~ ✅ 已加命中上限告警（2026-07-09）：`warnIfTruncated` 在任一类事实命中 500 上限时记 WARN，提示本轮输入可能被截断；持续触顶再改分页。
- **空 admin-token / 空白名单 = 全放行**，本机自用有意为之，但启动无 WARN 提示（见安全审计）。

---

## 四、做梦机制专项分析

### 4.1 结论先行

**你的做梦机制不是"不完善"，而是"名不副实 + 半条腿"。** 它实现得其实很干净（规则确定性、可测、只生成待审不自动改数据），但它做的事和系统说明模块 8 承诺的"梦境/进化"是**两件不同的事**：

- **系统说明的"夜间进化"承诺**：合并相似记忆、遗忘低价值记忆、从行为提炼假设规则、更新画像 → 这是**对记忆本身做新陈代谢**。
- **`DreamEngine` 实际做的**：扫任务失败、卡住草稿、草稿被拒、网关失败、召回为空 → 这是**运维健康度巡检**，产出的是"运营洞察"，不碰记忆。

这两件事都有价值，但**做梦机制目前只做了后者（运维巡检），前者（记忆新陈代谢）被我上一轮的 `MemoryEvolutionService` 接管了**。二者现在是**割裂的两套夜间任务**：

| 夜间任务 | 类 | 时间 | 干什么 | 输出 |
|---|---|---|---|---|
| 做梦 | `NightlyDreamJob` | 03:30 | 运维健康巡检 | `dream_insight`（待审洞察）|
| 记忆进化 | `MemoryEvolutionJob` | 04:00 | 记忆合并/遗忘/规则候选 | 改 `memory_item` + `hypothesis_rule` |

### 4.2 做梦机制"缺"的具体是什么

对照系统说明"梦境/进化"应有的能力，逐条看 `DreamEngine`：

| 承诺能力 | DreamEngine 现状 | 缺口 |
|---|---|---|
| 从成功经验中**反刍、提炼 SOP** | 只看**失败**（failedRuns、rejected、gatewayFailures），完全不看成功 | 🔴 只从失败学，不从成功学 |
| **情节记忆语义合并** | 不碰记忆 | 🔴 归到了 MemoryEvolutionService |
| **自动画像更新** | 只生成"建议检查画像"的洞察，不改画像 | 🟡 只提醒不执行 |
| 洞察**驱动后续动作** | `proposedAction` 字段写了建议动作，但**无任何执行器消费它** | 🔴 洞察是死信，生成后只能人工看 |
| LLM 参与做梦（真正"做梦"式联想） | 纯确定性规则，零 LLM | 🟡 谈不上"联想/反刍"，是 if-else 阈值 |

### 4.3 最关键的一条：洞察是"死信" —— ✅ 已解决（2026-07-09）

> **更新（2026-07-09）**：此问题已修复，详见 [dream-closed-loop-2026-07-09.md](dream-closed-loop-2026-07-09.md)。
> 新增 `DreamActionExecutor` 消费 `proposedAction`：安全可逆动作（当前为过期草稿补偿）自动执行，其余转 `hypothesis_rule` 候选交回主人确认。`approve()` 现在改状态 + 消费动作，返回 `ApproveResult`。做梦不再是死信。

（以下为修复前的原始判断，保留供追溯）

`DreamEngine` 每条洞察都带 `proposedAction`（如 `{"target":"memory_profile","action":"review_contact_profile"}`），设计意图是"告诉后续编排可以做什么"。但**全代码库没有任何东西消费 `proposedAction`**——洞察生成后落库 `dream_insight`，状态 `PENDING_REVIEW`，然后就停在那里等人工在控制台看。

这意味着做梦机制目前是一个**只写不读的巡检日志生成器**：它发现了"某 Agent 连续失败 3 次""某联系人草稿被拒 2 次"，但没有任何自动或半自动的闭环去处理。系统说明里"自我强化学习闭环"在做梦这条线上是断的。

### 4.4 做梦机制做对了什么（公正起见）

- **架构干净**：`Collector`（读）/ `Engine`（纯规则分析）/ `Service`（去重落库）三层拆分，`DreamEngine.analyze()` 是纯函数，好测。
- **安全边界正确**：只生成 `PENDING_REVIEW` 候选，绝不在夜间自动改记忆/画像/草稿/任务。
- **失败隔离 + 防脏数据**：`eventChannel` 对空 payload 返回 `UNKNOWN`，`safe()`/`safeTime()` 防 `Map.of` 收到 null。

### 4.5 做梦机制的改进建议（按价值排序）

1. ~~**接通洞察 → 动作**（最高价值）~~ —— ✅ 已完成（2026-07-09）：`DreamActionExecutor` 消费 `proposedAction`，`DRAFT_APPROVAL_STUCK` 接过期草稿补偿自动执行，其余转候选。详见 [dream-closed-loop-2026-07-09.md](dream-closed-loop-2026-07-09.md)。
2. ~~**从成功经验学，不只从失败学**~~ —— ✅ 已完成（2026-07-09）：新增 `TASK_SUCCESS_PATTERN` 规则，同一 Agent 窗口内成功 ≥3 次生成成功模式洞察，作为 SOP 沉淀信号。
3. ~~**明确做梦与记忆进化的分工边界**~~ ✅ 已完成（2026-07-09）：见 [dream-vs-memory-evolution-boundary-2026-07-09.md](dream-vs-memory-evolution-boundary-2026-07-09.md)，明确做梦=运维健康+经验发现（不改记忆）、记忆进化=记忆新陈代谢（改 memory_item），两者候选走同一 `hypothesis_rule` 确认入口。
4. ~~**`DreamInputCollector` 分页**~~ ✅ 已加命中上限告警（2026-07-09）：暂未改真分页（当前数据量远低于上限），改为 `warnIfTruncated` 命中上限即告警；持续触顶再升级为游标分页。

---

## 五、总体判断

对照九模块，**最伤价值主张的仍是模块 5/6**（变现 + 7×24 感知）——这跟 6-14 gap 分析一致：地基持续加深，能产出可见价值的房子还没盖起来。

做梦机制是个缩影：**代码质量不差，但做的事和承诺错位，且闭环是断的**。它现在是"运维巡检"，不是"记忆做梦"；生成的洞察无人消费，学习闭环断在"生成"和"生效"之间——和假设规则、价值评分是同一个病：**能力的最后一公里（生效/闭环）没收口**。

### 建议的下一步（三选一）

- **A 让做梦产生闭环** —— ✅ 已完成（2026-07-09）：接通 `proposedAction` 消费者 + 从成功经验提炼 SOP，详见 [dream-closed-loop-2026-07-09.md](dream-closed-loop-2026-07-09.md)。
- **B 让假实现变真**：上下文摘要器接真实 LLM + RAG 接真实 embedding。让两个"能跑但空转"的能力产生真实效果。
- **C 补价值主张**：接一个真实内容 MCP，让模块 5 第一次产出可见内容。

原排序 **A > B > C**，A 已完成。**剩余排序：B > C**。B 纯后端可测（让摘要器/RAG 从空转变真实），C 依赖外部 MCP server 环境最重。

> ~~遗留的系统性问题（贯穿做梦/假设规则/价值评分）：**候选规则"确认后生效"链路仍未做**。~~ —— ✅ 已完成（2026-07-09）：新增 `RuleActivationService`，`HypothesisRuleService.review()` 在 `APPROVED` 时按候选类型真正提升生效——`FACT_PATTERN` 把来源记忆提升为主人确认事实（置信度拉满 + `ownerConfirmed` 标记）、`PROCEDURAL_PATH` 把对应成功路径置信度提升到高位（`findBestPath` 优先复用）、`DREAM_INSIGHT` 记录激活审计。生效成功状态推进到新增的 `ACTIVATED`，失败隔离不破坏确认、`activation_note` 记原因供重试。迁移 `V16` 加 `activated_at`/`activation_note` 两列。
>
> **为什么不是"注入 easy-rules"**：认知引擎的 easy-rules 规则是 APPROVE/REJECT/SUSPEND 决策门，而三类候选都不天然产生门决策，强行注入只会造空管道。因此"生效"按类型分派到各自真正影响系统行为的位置（记忆置信度 / 执行路径优先级），产生可观察效果而非假实现。
