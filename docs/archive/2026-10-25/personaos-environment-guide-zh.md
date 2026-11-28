> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 环境文档（AI 快速上手手册）

> **文档目的**：让任何新会话的 AI / 开发者**不重读代码**即可掌握本项目的环境、架构与全部坑位。所有事实均基于代码原文核实，基准 commit：`e3647e3`（2026-07-26）。
> **生成日期**：2026-07-27 ｜ 本仓库根目录另有一份 `CLAUDE.md`（面向 Claude Code 的指令），本文档是它的**环境事实补充**，两者配合使用。
> **维护约定**：架构或依赖变更后应同步更新本文档；若事实与代码不符，以代码为准并修正本文档。

---

## 1. TL;DR（30 秒版）

- **是什么**：个人认知操作系统（Personal AI OS）。微信消息进 → 规则引擎决策 → LLM 生成回复 → **主人审批草稿（y/n/e）** → 经网关外发。附带长期记忆、做梦闭环、内容生产、研究复盘、多步编排、MCP 工具审批等子系统。
- **技术栈**：Java 17 + Spring Boot 3.2.3 + MyBatis-Plus 3.5.8 + PostgreSQL 16（Flyway V1–V17）+ Redis 7 + OkHttp；前端 React 18 + Vite 5（仅控制台 Landing 页）。**没有 Spring Security**。
- **启动三步**：`docker-compose up -d`（PG 5433 / Redis 6379）→ 设好环境变量（至少 AI key + owner ID）→ `mvn spring-boot:run`（端口 7824，默认 dev profile）。
- **三个最关键的不变量**：① 任务状态事实源在 PostgreSQL，Redis 只是调度信号；② 所有状态变更必须走 `TaskSnapshotStore`（唯一写路径 + 白名单校验）；③ AI 调用必须走 `AiRouterService`，业务代码禁止直调 `ClaudeService`/`DeepSeekService`。
- **三个最需要知道的坑**：① `/api/wechat/message` **无任何入站鉴权**，`fromId` 可伪造（评估 P0，对外部署前必须修）；② `application-prod.yml` 是**空文件**，生产部署没有任何生产语义；③ 白名单为空 = dev 模式全放行，`AdminHttpGuard` 未配 token = 管理面全放行（fail-open）。
- **完整问题清单**见 [`code-evaluation-2026-07-27.md`](code-evaluation-2026-07-27.md)。

---

## 2. 项目概况

| 指标 | 数值 |
|---|---|
| 主代码 | 245 个 Java 文件，约 20,230 行（`src/main/java/com/personaos` 下 26 个包） |
| 测试 | 71 个测试类，约 5,529 行；docs 记载最近一次全量 292 通过 / 0 失败 / 1 跳过（Testcontainers 需 Docker；以最新执行为准） |
| 数据库迁移 | Flyway V1–V17（自动）+ `db/optional/rag_pgvector.sql`（手动） |
| 提交历史 | 36 次提交，单作者，2026-04-25 → 2026-07-26 |
| 里程碑 | 多步编排 M1（task_plan）已落地；记忆进化引擎与做梦闭环已闭环；RAG/内容 MCP/Telegram 入站仍为占位或默认关闭 |
| 开发模式 | 个人项目 + AI 协作开发；`docs/` 下 40+ 份设计/评审文档构成完整决策链 |

---

## 3. 技术栈与依赖（`pom.xml` 要点）

| 组件 | 版本/说明 |
|---|---|
| Java / Spring Boot | Java 17，Spring Boot **3.2.3**（parent） |
| Web | `spring-boot-starter-web` + `starter-validation` + `starter-aop` |
| 持久层 | MyBatis-Plus **3.5.8**（`mybatis-plus-spring-boot3-starter`）+ PostgreSQL 驱动 42.6.1 |
| 迁移 | Flyway（版本随 Boot 管理，`validate-on-migrate: true`） |
| Redis | `spring-boot-starter-data-redis`（`StringRedisTemplate`，仅队列与草稿） |
| HTTP 客户端 | OkHttp **4.12.0**（⚠️ 全项目 12 处 `new OkHttpClient`，多数每调用新建、不复用） |
| 规则引擎 | easy-rules-core / easy-rules-mvel **4.1.0**（CognitionEngine Phase 1 用） |
| 工具链 | Lombok、Jackson、logstash-logback-encoder 7.4（结构化日志）、actuator、cache |
| 测试 | `spring-boot-starter-test` + Testcontainers（junit-jupiter + postgresql） |
| 明确未引入 | **无 Spring Security**；LangGraph4j 依赖在 pom 中被注释禁用（见 ADR `docs/adr/2026-07-05-runtime-langgraph4j-decision.md`） |
| 前端 | React 18.3.1 / TypeScript 5.7.3 / Vite 5.4.11 / zustand 4.5.5 / @tanstack/react-query 5.80.6 / lucide-react；**未集成进 `mvn package`** |

---

## 4. 目录结构地图

### 4.1 后端 26 个包（`src/main/java/com/personaos/`）

| 包 | 规模 | 职责一句话 |
|---|---|---|
| `runtime` | 26 文件 / 2412 行 | **任务内核**：TaskQueue（Redis 信号）、TaskWorker（消费）、TaskDispatcher（DB 扫描恢复）、TaskSnapshotStore（唯一写路径）、状态机与租约 |
| `ai` | 34 文件 / 2681 行 | AI 路由（AiRouterService 唯一入口）+ 6 家 Provider + `ai/gateway` 中转池（动态 API 端点、健康计数、熔断） |
| `memory` | 34 文件 / 3778 行 | 长期记忆（事实/证据/画像三层）+ 进化引擎 + 治理 + 程序性记忆（IF-THEN 模板） |
| `context` | 15 文件 / 1121 行 | 上下文组装与压缩（四级水位线、保护等级、摘要器接口化，**不依赖 AI provider**） |
| `mcp` | 14 文件 / 1269 行 | MCP 客户端/传输/工具注册与发现缓存 + 工具调用审批闭环 |
| `dream` | 12 文件 / 975 行 | 做梦闭环：夜间任务收集输入快照 → 纯规则 DreamEngine → 洞察 → 主人审批 → 动作白名单执行 |
| `config` | 12 文件 / 674 行 | 全部 `@ConfigurationProperties`（Persona/Security/Runtime/Rag/Mcp/Memory…）+ MybatisPlusConfig |
| `orchestration` | 11 文件 / 665 行 | 多步编排 M1：task_plan/task_plan_step、PlanStore、PlanExecutor、`runner/`（仅 InternalStepRunner/AiCallStepRunner） |
| `rag` | 10 文件 / 592 行 | pgvector 检索 + EmbeddingService（placeholder 默认、Ollama/OpenAI 可选） |
| `agent` | 9 文件 / 562 行 | AgentWorker SPI + 5 个实现（Social/OwnerCommand/Research/Content/Execution） |
| `research` | 8 文件 / 609 行 | 每日复盘 + RSS 采集源 |
| `cognition` | 7 文件 / 499 行 | 三阶段决策（4 条易规则 → 价值评分(默认关) → 程序性记忆(实际不可达)） |
| `wechat` | 7 文件 / 497 行 | 微信入口 Controller、网关客户端、消息转换、会话上下文 |
| `content` | 5 文件 / 693 行 | 内容生产流水线（脚本→视频审批→发布审批）+ checkpoint 恢复 |
| `approval` | 4 文件 / 631 行 | 草稿审批（DraftService、OwnerCommandDetector、DraftMessage） |
| `channel` | 6 文件 / 254 行 | 消息通道抽象（MessageChannel/MessageDeliveryService） |
| `persona` | 3 文件 / 580 行 | 人格系统提示词构建（PersonaService）+ PersonaMaskController + 环境信息 |
| `security` | 14 文件 / 616 行 | SecurityFilter、SecurityAspect(@SecureCheck)、ToolGuard 工具闸门、AdminHttpGuard、SecretCryptoService（AES-GCM） |
| `social` | 2 文件 / 289 行 | 社交回复编排（SocialReplyPipeline/SocialMessageHandler） |
| `model` | 5 文件 | IncomingMessage、DTO、枚举 |
| `feishu` / `telegram` | 各 1 文件 | 飞书/Telegram 出站通道适配器（**入站未实现**） |
| `execution` / `owner` / `infra` / `annotation` | 各 1 文件 | 执行入口 Controller / 主人身份服务 / JsonMapTypeHandler / @SecureCheck 注解 |
| 根 | 1 文件 | `PersonaOsApplication.java` |

### 4.2 其他目录

| 目录 | 说明 |
|---|---|
| `frontend/` | 控制台前端（`src/App.tsx` 1760 行单文件 + `src/landing/` 落地页 + `src/data` + `src/lib`）；dev 端口 5173，`/api` 代理到 7824；`dist/`、`node_modules/` 已 gitignore |
| `docs/` | 46 份设计与评审文档（见第 12 节索引）；`docs/adr/` 架构决策；`docs/archive/` 早期研究 |
| `src/main/resources/db/migration/` | Flyway V1–V17（见第 10 节） |
| `src/main/resources/db/optional/` | `rag_pgvector.sql` —— **手动执行**，不在 Flyway 路径 |
| `src/main/sql/` | ⚠️ **遗留分叉 SQL，禁止运行**（与 Flyway 已分叉） |
| `NodeJs/` | ⚠️ 本地安装的 OpenAI Codex CLI + node_modules，**未跟踪且未被 .gitignore 覆盖**，`git add -A` 会误提交——勿提交 |
| `patch_app.py` | ⚠️ 一次性前端补丁脚本（当前 no-op，硬编码绝对路径），可删除 |
| `.agents/` `.claude/` `.idea/` | 本地工具状态，已 gitignore |

---

## 5. 基础设施与启动

### 5.1 前置依赖

- JDK 17、Maven 3.x
- **PostgreSQL**（`localhost:5433`，库 `persona_os`，用户 `personaos`，密码 `personaos_dev_password`）——`docker-compose up -d` 一键起（postgres:16 + redis:7，带 healthcheck）
- **Redis**（`localhost:6379`，无密码）
- Docker（可选，跑 Testcontainers 集成测试时需要）
- Node 18+（仅前端开发需要）
- 外部微信网关（Python，默认 `http://localhost:5000`）——入站消息由它转换后 POST 到本应用，出站由本应用调它的 `/send`

### 5.2 启动命令

```bash
# 构建（跳过测试）
mvn clean package -DskipTests

# 运行（默认 dev profile，端口 7824）
mvn spring-boot:run

# 测试
mvn test                                  # 全量
mvn test -Dtest=TaskWorkerTest            # 单类
mvn test -Dtest=TaskSnapshotStoreTest#saveCreatesInitialQueuedSnapshotAndTransitionLog   # 单方法
```

前端：`cd frontend && npm install && npm run dev`（`http://127.0.0.1:5173`，`/api` 代理到 7824）。

### 5.3 启动前必须设置的环境变量

```bash
PERSONAOS_AI_DEEPSEEK_API_KEY=...      # 或 CLAUDE key；AI 路由默认 active=deepseek
PERSONAOS_OWNER_WECHAT_ID=...          # 主人微信 ID（审批通知与主人判定）
# 可选：
PERSONAOS_SECURITY_WHITELIST=id1,id2   # 联系人白名单；不设 = dev 模式全放行
PERSONAOS_ADMIN_TOKEN=...              # 管理面令牌；不设 = 管理接口全放行(fail-open)
PERSONAOS_SECRET_MASTER_KEY=...        # 中转池密钥加密主密钥；不设且中转池开启时加密会抛异常
```

> 完整变量清单见 `.env.example`（但注意：它**漏录**了 `PERSONAOS_AI_GATEWAY_POOL_*` 与 `PERSONAOS_SECRET_MASTER_KEY` 两组变量）。

---

## 6. 配置速查（`src/main/resources/`）

| 文件 | 内容 | 关键默认值与坑 |
|---|---|---|
| `application.yml` | 端口 7824、profile=**dev**、Flyway 开关、import 下面三个 config | `baseline-on-migrate: true + baseline-version: 0`：对遗留库会静默跳过结构校验 |
| `application-dev.yml` | PG/Redis 连接（全部 `${ENV:默认}`） | PG 默认密码 `personaos_dev_password` 写在仓库里 |
| `application-prod.yml` | ⚠️ **0 行空文件** | 生产无任何生产语义，会继承 dev 默认 |
| `config/persona.yml` | 人格、草稿超时(30min)、内容工具名、价值评分权重、位置(武汉)、天气、画像分析、owner 身份、Telegram/飞书、MCP、RAG、研究 cron、微信网关、新闻 RSS | owner-id 兼容旧变量 `PERSONAOS_WECHAT_OWNER_ID`；研究 cron 默认 `0 0 7 * * *` |
| `config/ai.yml` | AI 路由与 5 家 key/模型、中转池开关与熔断参数、上下文摘要器、secrets.master-key | **`gateway-pool.enabled` 默认 true 但 `master-key` 默认空**（开启即启动失败）；DeepSeek 默认模型 `deepseek-chat` |
| `config/security.yml` | `whitelist: []`（空=dev 全放行）、工具默认风险 `L3_EXTERNAL_WRITE`（=需审批）、content 工具风险覆盖 | 群消息一律不回复（安全层拦截） |

环境变量命名规律：配置树 `personaos.ai.deepseek.api-key` → `PERSONAOS_AI_DEEPSEEK_API_KEY`。

---

## 7. 核心架构（不变量）

### 7.1 请求主链路

```mermaid
flowchart LR
    GW[外部微信网关] -->|POST /api/wechat/message| ASP[SecurityAspect @SecureCheck 一道]
    ASP --> CTRL[WechatController]
    CTRL --> DET[OwnerCommandDetector]
    DET -->|OWNER_COMMAND 高优| TQ[TaskQueue]
    DET -->|SOCIAL_REPLY 普通| TQ
    TQ -->|PG snapshot + Redis 队列| WK[TaskWorker 3线程池]
    DISP[TaskDispatcher DB扫描恢复] --> WK
    WK --> AG{AgentWorker SPI 分发}
    AG --> SOC[SocialAgentWorker]
    AG --> OWN[OwnerCommandAgentWorker]
    SOC --> SEC2[SecurityFilter 二道]
    SEC2 --> COG[CognitionEngine 三阶段]
    COG --> RTR[AiRouterService 唯一AI入口]
    RTR --> DRAFT[DraftService 草稿+通知主人]
    OWN --> DRAFT
    DRAFT -->|y/n/e 审批| SEND[MessageDeliveryService]
    SEND --> GW2[微信/Telegram/飞书 出站网关]
```

### 7.2 任务状态机（`TaskTransitionPolicy` 显式白名单）

```mermaid
stateDiagram-v2
    [*] --> QUEUED: 首次写入只允许 QUEUED
    QUEUED --> READY: markReady
    QUEUED --> BLOCKED
    READY --> RUNNING: claim 原子条件UPDATE
    READY --> BLOCKED
    RUNNING --> READY: 重试/租约过期回收
    RUNNING --> SUSPENDED: 生成草稿待审批
    RUNNING --> BLOCKED
    RUNNING --> DONE
    RUNNING --> FAILED
    SUSPENDED --> RESUMED: 主人批准发送
    SUSPENDED --> BLOCKED
    SUSPENDED --> FAILED: 草稿过期补偿
    RESUMED --> RUNNING
    RESUMED --> SUSPENDED
    RESUMED --> BLOCKED
    RESUMED --> DONE
    RESUMED --> FAILED
    BLOCKED --> READY
    BLOCKED --> FAILED
    BLOCKED --> ARCHIVED
    DONE --> ARCHIVED
    FAILED --> ARCHIVED
    ARCHIVED --> [*]: 终态
```

> ⚠️ 白名单允许 `from == to`（同状态转移放行），这是并发审批重复外发的根因之一（见评估 P1-G）。
> ⚠️ `FAILED` 只允许 → `ARCHIVED`：审批发送失败后任务置 FAILED 会导致**重试必然抛 IllegalStateException**（评估 P1-K 状态死锁）。

### 7.3 数据存储职责

| 存储 | 职责 |
|---|---|
| PG `task_snapshot` | 每个任务最新状态（**权威事实源**） |
| PG `task_state_transition` / `task_event` / `task_run` | 全量流转审计 / 结构化事件流 / 运行记录 |
| PG `chat_message` | 会话历史 |
| PG `memory_item` / `memory_evidence` / `memory_profile` / `memory_recall_log` / `memory_evolution_log` | 长期记忆分层 + 审计 |
| PG `procedural_memory` | IF-THEN 执行模板（含置信度） |
| PG `pending_tool_call` / `tool_call_audit` | MCP 工具审批与审计 |
| PG `content_piece` / `task_checkpoint` / `task_plan(_step)` | 内容流水线 / 断点 / 多步编排 |
| PG `draft_message` / `dream_insight` / `research_report` / `hypothesis_rule` / `ai_gateway_*` | 草稿 / 梦洞察 / 研究报告 / 假设规则 / 中转池 |
| Redis `task:queue:high` / `task:queue:normal` | **调度信号**（list，右进左出，非事实源） |
| Redis `draft:<id>` | 待审批草稿（TTL = 30min 默认） |

### 7.4 关键不变量（改代码时必须遵守）

1. **单一写路径**：所有任务状态变更必须经 `TaskSnapshotStore`，禁止直接调 `TaskStateMapper`；每次变更同时写 `task_state_transition` 审计。
2. **Redis 只是信号**：任务可从 `task_snapshot` 扫描 `READY` 恢复；Redis 丢失不影响状态事实。
3. **DB 先行、Redis 仅唤醒**：重试必须先在 PG 落 `READY+retryCount`，再推 Redis；推送失败只 warn（Dispatcher 兜底）。
4. **防双领**：领取必须用 `TaskStateMapper.claim`（带 WHERE 的原子 UPDATE），禁止读后写。
5. **AI 唯一入口**：业务代码只能调 `AiRouterService.chat()`；不得直调 `ClaudeService`/`DeepSeekService`。
6. **persona 隔离**：`PersonaService` 只允许在 `SocialAgentWorker → MessageHandler` 链路使用；其他 Agent 必须用 `buildNeutralSystemPrompt()`。
7. **Agent 扩展**：新增 Agent 实现 `AgentWorker` + `@Component` 即可，禁止在 `TaskWorker` 加 if 分支。
8. **迁移纪律**：新变更写 `V{n+1}` 迁移、`IF NOT EXISTS`、不回改历史迁移（checksum 安全）；`db/optional` 与 `src/main/sql` 不要混入。
9. **工具闸门**：MCP 工具执行必须经 `ToolGuard` 裁决（ALLOW/REQUIRE_APPROVAL/DENY），审批用 `claimPending` 原子占位。
10. **任务 ID 全 UUID；草稿 ID 6 位十六进制**（有意为之，便于手机输入——但这是评估 P0-3 的可枚举面）。

---

## 8. 关键文件速查表（改什么看哪里）

| 想做什么 | 看这里 |
|---|---|
| 改任务状态流转规则 | `runtime/TaskTransitionPolicy.java` |
| 改任务状态写入逻辑 | `runtime/TaskSnapshotStore.java`（唯一写路径） |
| 改领取/租约/回收 SQL | `runtime/TaskStateMapper.java`（手写原子 UPDATE） |
| 改入队/重试预算 | `runtime/TaskQueue.java`（`canRetry` 硬编码 `< 3` = 初始+3 重试共 4 次执行） |
| 改后台消费/心跳 | `runtime/TaskWorker.java`；恢复扫描 `runtime/TaskDispatcher.java` |
| 新增 Agent 类型 | `agent/AgentWorker.java` + 参照 5 个实现 |
| 改微信入口/安全切面 | `wechat/controller/WechatController.java`、`security/aspect/SecurityAspect.java`、`annotation/SecureCheck.java` |
| 改内容过滤/白名单 | `security/SecurityFilter.java`（归一化仅 lowercase+去空白，无 NFKC） |
| 改审批流/草稿 | `approval/service/DraftService.java`、`approval/service/OwnerCommandDetector.java` |
| 改 AI 路由/fallback | `ai/AiRouterService.java`；Provider：`ai/ClaudeService`、`DeepSeekService`、`ai/gateway/*` |
| 改 MCP 审批 | `mcp/ToolApprovalService.java`、`mcp/McpToolService.java`、`security/tool/ToolGuard.java` |
| 改认知决策 | `cognition/CognitionEngine.java` + `cognition/rules/*`（Phase 3 实际不可达，见坑 12） |
| 改记忆 | `memory/longterm/service/LongTermMemoryService.java`、`MemoryEvolutionService.java`、`memory/MemorySubjectResolver.java`、`memory/SensitiveMemoryFilter.java` |
| 改 RAG | `rag/RagService.java`、`rag/EmbeddingService.java`（维度 768 需与 `db/optional/rag_pgvector.sql` 对齐） |
| 改上下文压缩 | `context/ContextAssembler.java`、`context/ContextOptimizer.java`（token 估算=字符数/4，中文失真） |
| 改做梦 | `dream/DreamEngine.java`（纯规则）、`dream/DreamInsightService.java`、`dream/DreamActionExecutor.java`（动作白名单） |
| 改编排 | `orchestration/PlanStore.java`、`PlanExecutor.java`、`orchestration/runner/*`（仅 INTERNAL/AI_CALL 有执行器） |
| 改内容流水线 | `content/ContentPipelineService.java`、`content/ContentToolApprovalListener.java` |
| 改配置项 | `config/*Properties.java` + 对应 yml |
| 改管理接口鉴权 | `security/AdminHttpGuard.java`（fail-open） |
| 改密钥加密 | `security/SecretCryptoService.java`（SHA-256 派生 AES-GCM） |

---

## 9. 数据库迁移索引（Flyway）

| 版本 | 内容 | 版本 | 内容 |
|---|---|---|---|
| V1 | 核心 schema（任务/消息/程序记忆） | V10 | pending_tool_call 表 |
| V2 | 运行时审计表 | V11 | content_piece 表 |
| V3 | 长期记忆三表 | V12 | AI 中转池表 |
| V4 | 记忆审计与身份映射 | V13 | task_checkpoint 表 |
| V5 | draft_message 表 | V14 | content_piece 工作流扩展（⚠️ 缺 pending_id 索引） |
| V6 | task_dispatcher 字段 | V15 | 记忆进化表 |
| V7 | research_report 表 | V16 | 假设规则激活表 |
| V8 | tool_call_audit 表 | V17 | task_plan / task_plan_step（M1 编排） |
| V9 | dream_insight 表 | optional | `rag_pgvector.sql`：vector 扩展 + `rag_document`(vector(768)) + ivfflat 索引（**手动执行**） |

---

## 10. 已知问题与坑（供 AI 决策，2026-07-27 评估结论）

> 完整清单（P0×3 / P1×17 / P2 约 60 / P3 约 40，均含 `文件:行号` 证据与修复建议）见 [`code-evaluation-2026-07-27.md`](code-evaluation-2026-07-27.md)。

### 10.1 安全（对外部署前必修）

| # | 问题 | 位置 |
|---|---|---|
| P0-1 | 微信入站无签名/鉴权，`fromId` 请求体可伪造冒充主人 | `WechatController.java:44` |
| P0-2 | 审批异步路径无身份复核（`e` 命令可向任意目标发任意文本） | `OwnerCommandAgentWorker.java:67`、`DraftService.java:164` |
| P0-3 | 草稿 ID 6 位十六进制 + 全链无限流，可枚举爆破 | `DraftService.java:116` |
| P1 | 黑名单无 NFKC/零宽归一化，全角/同形字可绕过 | `SecurityFilter.java:115,122` |
| P1 | 管理面未配 token 全放行 + 中转池管理接口 SSRF/投毒链 | `AdminHttpGuard.java:37-39` |
| P1 | 中转非 2xx 响应体原样进日志，可回显泄露 API Key | `OpenAiCompatibleGatewayClient.java:78` |
| P1 | 用户昵称/历史无隔离拼入 system prompt（persona 覆盖注入） | `PersonaService.java:52` |

### 10.2 正确性/并发（网络抖动下会出错）

- 审批外发**无幂等门闩**：并发双 y / 网关超时重试会重复发送消息（`DraftService.java:176-192,284-295`）。
- 网关发送失败后任务 FAILED + 草稿 PENDING **死锁**：重试必抛 `IllegalStateException`（`FAILED` 只允许 → ARCHIVED）。
- 租约丢失后旧线程仍可写终态；`prepareRetry` 会覆盖新执行者的领取（`TaskWorker.java:142-159`）。
- 同会话并发消息无串行化：上下文过期、`conversationStep` 竞争（`ChatMessageService.java:134-138`）。
- 记忆 upsert 非原子（`LongTermMemoryService.java:183`）；进化引擎整轮无事务/无锁（`MemoryEvolutionService.java:88-97`）。
- Dream `approve()` 非原子，重复/并发批准会重复消费动作（`DreamInsightService.java:122-128`）。
- 编排 RUNNING 遗留步骤无守卫直接重跑，隐含"执行器必须幂等"契约（`PlanExecutor.java:112-118`）。

### 10.3 潜伏缺陷（"配置好了才炸"）

- `ProceduralMemory.executionPath`：String 字段配了 `JsonMapTypeHandler`（Map 处理器），写入 ClassCastException / 读取反射失败——当前无调用方所以没炸，一旦 PROCEDURAL_PATH 候选被激活即命中（`ProceduralMemory.java:34-35`）。
- RAG 向量维度 768 靠人工对齐：DB 列、配置、provider 三处无校验，换模型即 DB 层 500（`rag_pgvector.sql:25`）。
- 中转池默认开启但 master-key 默认空 → 开箱启动即失败（`config/ai.yml:6,52-53`）。
- `RssResearchSource` 按 UTF-16 截断 180 字符，可切碎 emoji 拖垮整条研究流水线（`RssResearchSource.java:315-323`）。

### 10.4 环境与仓库坑

1. `application-prod.yml` 是**空文件**（生产无语义）。
2. `NodeJs/`（Codex CLI + node_modules 数百 MB）未跟踪且未被 `.gitignore` 覆盖。
3. docker-compose 的 PG/Redis 端口绑 `0.0.0.0`，密码为仓库内公开默认值。
4. `src/main/sql/` 5 个分叉 SQL 仍被跟踪（勿运行）。
5. `patch_app.py` 已 no-op，可删。
6. 唯一真集成测试 `RuntimeRecoveryPostgresIntegrationTest` 未禁用 Worker/Dispatcher 后台线程（隐式依赖本机 Redis）；Testcontainers 已设 `disabledWithoutDocker`。
7. 规则入口已收敛到根目录 `AGENTS.md`；旧文档仍可能保留历史命令或流程描述，遇到冲突应以当前代码和迁移脚本为准。
8. `LongTaskEngine` @Deprecated 无调用方；`TaskQueue.requeue()` 死代码；`DecisionContext.isStranger()` 死方法。
9. 认知 Phase 3（程序性记忆）在真实链路上**不可达**（taskType 硬编码 SOCIAL_REPLY 且被排除）；`GroupMessageRule` 永不命中（安全层先拦截）。
10. `DEEPSEEK_REASONING` 路由不切换模型（与 `DEEPSEEK_DEFAULT` 等效）。

### 10.5 测试地图

- 71 个测试类：约 66 个 mock 单测 + 4 个真实 HTTP（微信/Telegram/飞书/MCP transport）+ 1 个 Testcontainers 集成。
- **零测试包**：`persona`（人格隔离契约无直接测试）、`config`、`infra`（JsonMapTypeHandler）、`channel`（MessageDeliveryService）。
- 薄弱：7 个真实 AI Provider（DeepSeek/Claude/Gemini/Ollama/OpenAI/GLM/网关客户端）零测试；定时任务（NightlyDreamJob/DailyResearchJob）零测试。
- 空测试目录（有意图无实现）：`wechat/service`、`persona`、`handler`。

---

## 11. 文档地图（`docs/`）

| 主题 | 文档 |
|---|---|
| 总体阅读指南 | `personaos-code-map-zh.md`（26K）、`personaos-reading-guide-and-code-reference-zh.md`（80K，最全）、`document-reading-guide-zh.md` |
| 架构 | `personaos-architecture.md`、`task-state-machine-postgres.md` |
| 记忆系统 | `personaos-memory-system-design-2026-06-06.md`（30K）、`memory-evolution-engine-design-2026-07-08.md`（15K） |
| 做梦 | `dream-closed-loop-2026-07-09.md`、`dream-vs-memory-evolution-boundary-2026-07-09.md` |
| 编排 | `multi-step-orchestration-design-2026-07-26.md`、`multi-agent-kanban-control.md`（21K） |
| 中转池 | `ai-gateway-pool-design-zh.md` |
| 前端 | `landing-page-plan-2026-07-10.md`、`frontend-redesign-plan-2026-07-10.md` |
| 评审与审计 | `code-audit-2026-07-05.md`、`code-audit-2026-07-08.md`、`execution-chain-audit-2026-07-10.md`、`architecture-review-verification-and-fixes-2026-07-26.md`、**`code-evaluation-2026-07-27.md`（本环境文档的配套问题清单）** |
| 决策记录 | `adr/2026-07-05-runtime-langgraph4j-decision.md` |
| 部署 | `local-runtime-setup.md` |
| 已知未实现 | `unimplemented-and-degraded-features-2026-07-08.md`（13K）、`remaining-gaps-2026-07-09.md` |

---

## 12. 给 AI 的开发工作流建议

1. **开始任务**：读根目录 `AGENTS.md`，再按任务读取本文件相关章节、目标文件和测试；不要求通读本文档。
2. **动状态机/队列/审批**：检查 `TaskTransitionPolicy` 和 `TaskSnapshotStore`；行为改动补有意义的失败/并发回归，验证范围按风险选择。
3. **动 SQL/表结构**：只加 `V{n+1}` 迁移，`IF NOT EXISTS`，不回改旧迁移；新增查询路径先看是否缺索引（V14 教训）。
4. **动 AI 调用**：走 `AiRouterService`；错误体进入日志前截断/脱敏；不要每调用 `new OkHttpClient`（全项目 12 处待收敛）。
5. **动安全**：身份字段永远视为不可信输入；新入口必须显式接入 `@SecureCheck` + `SecurityFilter`（全仓目前仅微信入口一个挂载点）。
6. **跑测试**：遵循 `AGENTS.md` 的验证矩阵。Docker 不可用时，Testcontainers 测试可能跳过；必须在结果中说明，不把跳过当作通过。
7. **收尾**：只更新受影响的事实或命令；不为一次局部改动同步重写本文件和 `CLAUDE.md`。

---

*本文档与 `code-evaluation-2026-07-27.md` 配套：一份讲"环境与怎么上手"，一份讲"问题与怎么修"。*
