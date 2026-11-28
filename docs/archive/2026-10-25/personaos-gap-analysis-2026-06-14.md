> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 现状真相：设计 vs 实现差距分析

> 日期：2026-06-14
> 范围：对照 `系统说明.txt`（9 模块目标态）核对 `C:\projects\personaos` 实际源码。
> 核对方式：直接读 `src/main/java`（137 个 Java 文件）、`src/main/resources/db/migration`（V1–V5）、`src/test`（29 个测试）、`frontend/src`，而非只读文档。
> 这份文档是"现状真相"基准。它会过时——每完成一项，回来把对应状态从 🔴/🟡 改成 🟢，不要再新开一份重复的现状文档。

## 一句话结论

后端**内核 seam 扎实且在持续加深**（安全三关、状态机、运行审计、`AiProvider` 抽象、`ContextAssembler` + 上下文压缩、长期记忆一期都是真的）；但支撑项目**价值主张**的几块——可恢复运行时、分级执行器、MCP、内容/研究 Agent——基本还没动。当前是"地基稳，但还没盖出能住人的房子"。

## 9 模块落地度

| 模块 | 设计承诺 | 实际代码 | 状态 |
|---|---|---|---|
| 1 主人 | 微信 y/n/e、控制台、定时触发 | y/n/e ✅ `OwnerCommandAgentWorker` ✅ 草稿过期补偿 ✅ 前端已连真实后端(`fetch /api/...`) ✅；定时发指令几乎没有 | 🟡 基本可用 |
| 2 安全层 | 注入检测+白名单+金融强制审批 | 三关都在（`SecurityFilter`/`SecurityAspect`+4 条认知规则）✅ | 🟢 真（仅限**消息文本**层） |
| 3 运行时内核 | 可恢复调度器、3 种进程、断点续跑 | 状态机 ✅ run/event 审计 ✅ **TaskDispatcher + claim/lease 已落地（崩溃可恢复）** ✅；`task_checkpoint` 已补业务断点；**无常驻 7×24 进程**；LangGraph4j 已决策暂不启用 | 🟢 崩溃不丢任务；常驻进程仍缺 |
| 4 认知内核 | 三阶段（规则/Qwen2 评分/经验检索） | 阶段一硬规则 ✅ 阶段三程序记忆检索 ✅ 置信度回写 ✅；**阶段二价值评分已接入（可配置 API/Ollama，默认关闭，超时/失败放行）** ✅ | 🟢 三阶段齐备（评分默认关闭待调优） |
| 5 Agent 层 | 社交/内容/研究/执行 四 Agent | **社交**(用人格)✅ + **研究**(只读日报)✅ + 主人命令✅；`AgentDescriptor` 多 lane 已验证 ✅ | 🟡 **社交/研究已落地，内容/执行仍缺** |
| 6 分级执行器 | L1 沙箱/L2 预授权/L3 强制挂起 | **动作级风险策略 ToolGuard（风险判定+审批裁决+审计）已建** ✅；Docker 沙箱、L1-L3 真实执行器仍无 | 🟡 安全策略骨架就位，执行器仍缺 |
| 7 MCP Skill 层 | MCP 客户端、工具注册表、tools/call | **客户端基座已建**（`mcp` 包：tools/list 发现 + 注册表 + ToolGuard 把关 tools/call，默认关闭，HTTP 传输未联调） | 🟡 基座就位，传输待联调 |
| 8 可进化记忆 | 工作/情节(Chroma)/语义/程序 + 夜间进化 | 工作(Redis)✅ 程序(IF-THEN)✅ 长期一期+治理+跨平台身份 ✅；**情节语义检索改用 pgvector 基座（需手动启用）** ✅；记忆**合并/遗忘进化仍未实现** | 🟡 语义检索有基座，进化引擎缺 |
| 9 基础设施+Token 池 | PG/Chroma/Redis/MinIO + 6 家路由 | PG ✅ Redis ✅ Flyway ✅ `AiProvider`+fallback ✅ **pgvector RAG 基座替代 Chroma** ✅；**无 MinIO**，6 家路由只有 Claude/DeepSeek/Ollama **3 家** | 🟡 半（RAG 基座已补） |

## 5 个硬伤（按严重度）

### 硬伤 1：运行时还不是可恢复调度器（最高优先级）
`TaskWorker.pollLoop` 靠 `TaskQueue.poll()` 从 Redis `leftPop` 取任务，`task_snapshot` 只存快照、**没有 claim/lease 字段**。进程在 `poll()` 之后、`markDone` 之前崩溃 → 任务卡在 `RUNNING` 且无人回收，Redis 信号已消费 → **任务蒸发**。
6-07 整改路线图把它列为 P0-1，但实际 V4 迁移给了"记忆审计+身份"，dispatcher 字段一直没落。
→ **本轮 B 修复**：`TaskDispatcher` + lease/claim（见执行计划文档）。

### 硬伤 2：LangGraph4j 是"僵尸依赖" — ✅ 已收敛
早期 `pom.xml` 引入 `langgraph4j-core` + `langgraph4j-postgres-saver`，但全代码库零 import。
现在已明确决策：当前不启用 LangGraph4j，相关依赖在 `pom.xml` 中注释；断点续跑由
PersonaOS 自研运行时、`task_snapshot` 和 `task_checkpoint` 负责。未来是否接入见
[ADR](../../adr/2026-07-05-runtime-langgraph4j-decision.md)。
→ 当前已按方案 A 收敛：保留自研运行时，注释 LangGraph4j 依赖，未来有复杂图编排需求再评估。

### 硬伤 3：认知阶段二（价值评分）一直是 TODO — ✅ 已解决（第二轮 P1-F）
原 `// TODO: 接入Qwen2` 已落地为 `ValueScoringService`：异步带超时、失败 fail-open、provider 可配置（默认 API / 可切 Ollama）、默认关闭（不给每条消息加成本）。三阶段决策已齐备。
→ 后续：加载系统说明里的"价值权重向量"做更精细打分；评估是否默认开启。

### 硬伤 4：安全只覆盖"消息文本"，不覆盖"动作" — ✅ 策略层已解决（第二轮 P1-E）
`ToolGuard`（`ToolRiskPolicy` + `ApprovalPolicy` + `ToolCallAuditStore`/`tool_call_audit`）已建：动作级风险判定 + 审批裁决 + 全量审计，未知工具默认需审批、L4 默认拒绝。接 MCP / 执行 Agent 时强制走此闸门。
→ 仍缺：Docker 沙箱与 L1-L3 真实执行隔离（模块 6 的"独立进程"部分）。

### 硬伤 5：记忆"进化引擎"名不副实
设计模块 8 说"进化引擎每晚合并相似事件、遗忘低访问记忆"。实际 `memory` 包内**搜不到任何 merge/遗忘/进化实现**。`DreamEngine`(274 行) 是好东西，但它干的是另一件事——从任务失败/草稿卡顿/网关失败里生成**运营洞察候选**，不是记忆的语义合并与遗忘。加上没有 Chroma，"按语义找相似历史经验"这条链是断的。

## 完全没作为清单（设计写了、代码为零）

- ~~MCP Skill 层~~ → ✅ 客户端基座已建（tools/list+tools/call+ToolGuard 把关）；HTTP 传输待联调、写工具执行隔离未做
- 内容 Agent（模块 5，设计原话"系统产生收益的核心"）
- ~~研究 Agent~~ → ✅ 已落地只读每日复盘（外部 7×24 感知仍缺，待 MCP/RAG）
- 执行 Agent + L1/L2/L3 真实执行器（模块 5/6；动作级安全策略 ToolGuard 已先行）
- ~~Chroma~~ → ✅ 已用 pgvector 基座替代（需手动启用）；MinIO（媒体存储）仍缺
- Gemini Flash / Groq Llama3 两档路由
- Telegram / 飞书真实发送（仍是会抛异常的骨架）

## 做得扎实的地方（公正起见）

三关安全、`TaskTransitionPolicy` 白名单状态机、`task_run`/`task_event` 审计事实源、`AiProvider`+fallback 抽象、`ContextAssembler`+上下文压缩（超出原计划）、长期记忆一期+治理+跨平台身份合并、Flyway 版本化迁移、前端已接真实接口（mock 已删）。最近几周明显在照整改路线图逐条推进，节奏对。

## 一个比现有文档更尖锐的判断

6-07 整改路线图几乎全在"加深后端 seam"——方向对，但**回避了一个事实**：系统说明里白纸黑字写着项目对主人的意义是"变现自循环"和"7×24 替你感知"，而这两块（内容 Agent、研究 Agent）恰恰一行没写。后端 seam 可以无限加深，但若不尽快落地哪怕一个**能产出可见价值的 Agent**，项目会长期停在"很稳的地基 + 没有房子"。

所以本轮的执行顺序刻意与纯后端路线略有不同：**先把运行时夯到"崩溃不丢任务"即可（B），紧接着插一个只读研究 Agent 跑出每日复盘（C），让系统第一次对主人产生外部价值**，再回到 ToolRiskPolicy → MCP → 执行 Agent 这条线。详见 `personaos-execution-plan-2026-06-14.md`。
