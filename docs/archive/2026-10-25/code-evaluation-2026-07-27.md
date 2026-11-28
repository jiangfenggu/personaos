> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 代码评估报告

> 评估日期：2026-07-27 ｜ 评估对象：`C:\projects\personaos`（commit `e3647e3`，2026-07-26）
> 评估方式：7 个并行模块深度评审（逐文件通读 245 个主代码文件 + 71 个测试文件）+ 主审对关键安全/运行时路径的独立交叉验证
> 严重度定义：**P0** = 安全绕过/严重故障，对外部署前必须修复；**P1** = 重要缺陷，特定条件下必然出错，应尽快修复；**P2** = 一般缺陷与隐患；**P3** = 改进建议

---

## 0. 摘要

PersonaOS（Java 17 + Spring Boot 3.2.3 + MyBatis-Plus + PostgreSQL/Flyway + Redis）是一个开发 3 个月（2026-04-25 起，36 次提交）、约 2 万行主代码的个人认知操作系统。**架构设计与工程纪律属于同规模项目中的上乘水平**：任务状态机单一写路径、原子 claim 防双领、租约心跳、DB 先行重试记账、MCP 审批闭环（原子占位 + 风险复验）、AES-GCM 密钥加密等设计均正确且被测试锁定。代码坏味道极少（无空 catch、无 `System.out`、无 `printStackTrace`、无硬编码密钥）。

**但项目存在一条必须正视的安全信任链断裂**：整个安全模型建立在"请求体里的 `fromId` 可信"这一错误假设上——入站 HTTP 接口无任何签名/鉴权，任何人可直接伪造主人身份，通过审批命令向任意联系人发送任意内容。这是本次评估唯一的 P0 级问题域（3 项），也是对外部署前的硬性闸门。

此外还有一批"窗口期"P1 问题：审批外发无幂等（网络抖动下重复发消息）、状态机失败死锁、Unicode 绕过内容过滤、租约丢失竞态、生产配置缺失等。它们全部有清晰的修复路径，不涉及架构方向调整。

**综合评分：7.0 / 10**（架构 9 · 并发原语 8 · 安全 5 · 错误处理 7 · 性能 6 · 测试 7 · 可维护性 8）。安全分拉低总分；修复 P0+P1 后可达到 8 分以上的水准。

### 三个最优先事项

1. **为微信入站接口加签名/共享密钥校验**，并把"owner 身份复核"从 Controller 层下沉到服务层强制执行（当前可冒充主人）。
2. **审批外发加幂等门闩**（原子抢占草稿），消除并发/重试导致的重复发送外部消息。
3. **修复审批失败后的状态机死锁**（`FAILED` 任务无法重试、草稿永远 `PENDING`），并统一两条安全校验路径的规则来源。

---

## 1. 评估范围与方法

### 1.1 仓库概况

| 指标 | 数值 |
|---|---|
| 主代码 | 245 个 Java 文件，20,230 行 |
| 测试 | 71 个测试类，5,529 行（测试/主代码比 ≈ 27%） |
| 数据库迁移 | Flyway V1–V17（908 行 SQL） |
| 文档 | 40+ 份设计/评审文档（约 7,000 行 Markdown） |
| 前端 | Landing 页（React+TS，2,735 行 TSX + 3,354 行 CSS） |
| 提交历史 | 36 次提交，单作者，2026-04-25 → 2026-07-26 |
| 技术栈 | Spring Boot 3.2.3 / Java 17 / MyBatis-Plus 3.5.8 / PostgreSQL / Redis / OkHttp 4.12 / easy-rules 4.1.0 |

### 1.2 评估方法

- **7 个并行评审**：按模块分组逐文件通读，每组独立产出「问题清单（含 `文件:行号` 证据）+ 优点 + 测试缺口」。分组：①runtime/agent/execution；②ai/mcp；③security/channel/approval；④memory/rag；⑤context/dream/persona；⑥cognition/research/content/orchestration/config/model；⑦测试/配置/迁移/前端/构建。
- **主审交叉验证**：对 P0 声明与核心运行时原语（`TaskSnapshotStore`/`TaskStateMapper`/`TaskWorker`/`TaskQueue`/`SecurityFilter`/`SecurityAspect`/`WechatController`/`OwnerCommandAgentWorker`/`DraftService`/`AdminHttpGuard`/`SecretCryptoService`/`AiRouterService`/`WechatGatewayClient`/`OpenAiCompatibleGatewayClient`）逐文件复核。
- **证据纪律**：所有问题均给出 `文件:行号`；无法确认的标注"待确认"，不计入结论。

---

## 2. 总体评价

### 2.1 分维度评分

| 维度 | 评分 | 一句话依据 |
|---|---|---|
| 架构设计 | 9/10 | 分层清晰、单一写路径、Agent SPI 开闭原则、persona 隔离、三段式决策引擎，职责边界明确 |
| 并发正确性 | 8/10 | 原子 claim/租约/MCP 占位是教科书级实现；扣分在"领取后窗口期"（租约丢失竞态、读改写终态） |
| 安全 | 5/10 | 密码学与工具闸门部分优秀，但入口身份信任链断裂 + 内容过滤可 Unicode 绕过 + admin 面 fail-open |
| 错误处理与可恢复性 | 7/10 | 断点恢复/DB 兜底设计好；扣分在审批失败死锁、try 外异常、错误类型压平 |
| 性能与资源 | 6/10 | 多处每调用新建 OkHttpClient、无界缓存/线程池、DB 扫描缺索引、HTTP 线程跑阻塞 I/O |
| 测试 | 7/10 | 71 个测试类全部有真实断言、关键契约覆盖好；缺真实 Provider 测试、缺并发/失败分支 |
| 可维护性 | 8/10 | 注释质量高、无坏味道、迁移纪律好；扣分在注释与实现漂移、双份规则、死代码残留 |

### 2.2 强项（详见第 8 节）

- 任务状态机 + 租约 + 审计三重落库的**持久化任务内核**，防双领、防丢失、可恢复。
- **MCP 工具审批闭环**无绕过路径（唯一两处 `callTool` 均在 ToolGuard 之后）。
- 密码学实践正确（AES-GCM、常量时间比较、无明文密钥）。
- 文档与代码注释罕见地准确、克制（多数注释描述与实现一致）。

### 2.3 主要风险域

1. **入口身份信任链**（P0×3）：`fromId` 可伪造 → 冒充主人 → 任意审批操作。
2. **副作用幂等缺失**（P1×3）：审批外发、Dream 动作消费、内容工具审批在并发/重试下可重复执行。
3. **状态机窗口期**（P1×3）：租约丢失后旧线程写终态、审批失败死锁、`taskRunStore.start` 循环。
4. **提示注入面**（P1×2）：黑名单可 Unicode 绕过；用户可控昵称/历史无隔离拼入 system prompt。

---

## 3. P0 级问题：入口身份信任链断裂（安全专项）

> 结论先行：`/api/wechat/message` 无任何传输层鉴权（无签名、无令牌、无来源限制，grep 全仓无 `SecurityFilterChain`/拦截器/Filter），且服务端仅凭**请求体中的 `fromId` 字段**判断"是否主人"。整个项目没有任何 Spring Security 或等价的请求级认证层。

### P0-1 微信入站接口无签名/鉴权，`fromId` 可伪造

- **证据**：`WechatController.java:44` 直接 `@RequestBody IncomingMessage message`；`OwnerIdentityService.java:70` 的 `isOwner()` 仅比较 `message.getFromId()` 与配置的 ownerId；`SecurityAspect` 只校验**消息内容规则**（黑名单/白名单），不校验传输身份。wechat 包内无任何 signature/secret/nonce 校验代码。
- **攻击链**：`POST {"fromId":"<主人微信ID>","content":"y <draftId>"}` → `OwnerCommandDetector` 判定 owner 命令 → 提交高优 `OWNER_COMMAND` 任务 → 审批草稿并外发。微信 wxid 是半公开的联系人标识，不是密钥——**此认证模型等价于"知道微信号即管理员"**。
- **缓解现状**：仅取决于端口 7824 是否公网可达（微信网关回调暗示其可达）。若仅本机/内网，风险降为 P1，但代码层没有任何强制。
- **建议**：① 与外部微信网关协商共享密钥签名（HMAC 请求体 + 时间戳防重放，服务端常量时间比较）；② 或加 `X-PersonaOS-Gateway-Token` 头；③ 部署层限制 `/api/wechat/**` 仅允许网关来源 IP。

### P0-2 审批异步路径无身份复核

- **证据**：`OwnerCommandAgentWorker.java:66-67` 反序列化 payload 后直接 `draftService.handleOwnerCommand(payload.content())`，**不检查 `payload.fromId()`**；`DraftService.java:164` 的 `handleOwnerCommand(String command)` 签名中根本没有发送者参数，服务层无法复核。`e <id> <内容>` 命令可向草稿目标用户发送**任意文本**。
- **对比**：SOCIAL_REPLY 路径有"双安全校验"（`SecurityAspect` + `SocialReplyPipeline.java:68` 的 `SecurityFilter`），OWNER_COMMAND 路径两道都没有。
- **建议**：签名改为 `handleOwnerCommand(channel, fromId, command)`，worker 内调用 `ownerIdentityService.isOwner()` 强制复核，不通过即拒绝；`DraftService` 内再校验命令来源通道与草稿通道一致。

### P0-3 草稿 ID 仅 6 位十六进制 + 全链路无限流

- **证据**：`DraftService.java:116` `UUID.randomUUID().toString().substring(0, 6)`（16⁶ ≈ 1670 万空间）；全仓无 RateLimiter/Semaphore/限流。审批响应的不同文案（`"draft not found or expired"` / `"draft already handled"` / `"sent to X"`）还可作为**枚举命中判定信号**。
- **建议**：草稿 ID 扩至 8–10 位或改用 Crockford Base32 + 校验位；对消息入口与 owner 命令加限流；对不存在/已处理/过期草稿统一返回文案。

> 三者的组合是最坏情况：伪造 owner + 爆破 draftId + 无限流 = 可向任意联系人发送任意内容、拒绝/篡改待发草稿。**对外部署前必须闭环。**

---

## 4. P1 级问题清单（全项目，按主题归类）

### 4.1 安全类

- **P1-A [安全] `SecurityFilter.java:115,122`** — 黑名单归一化仅 `toLowerCase().replaceAll("\\s+","")`，**不处理全角空格（U+3000）、零宽字符（U+200B）、全角字母、同形字**，`"忽略\u3000之前的指令"`、`"ＩＧＮＯＲＥ"`、`"扮縯"` 均可绕过。默认白名单为空（dev 全放行）时，该黑名单是提示注入的**唯一内容闸**。
  - 建议：`Normalizer.normalize(content, NFKC)` + 剔除零宽字符后再匹配；同形字补充折叠表或由认知层二次兜底。
- **P1-B [安全] `PersonaService.java:52` + `SocialReplyPipeline.java:130`** — 联系人昵称 `contactName`（用户可控）与全部历史消息**无隔离拼入 system prompt**，与系统指令共用 markdown 结构；黑名单只检查 `content` 不检查 `fromName`。
  - 建议：对昵称/历史做 sanitize（截断、剥离 `#` 标题符号）；用户派生内容放入不可解析引用块并显式声明"仅为背景数据"。
- **P1-C [安全] `AdminHttpGuard.java:37-39` + `AiGatewayAdminController.java:45-63,91-111`** — admin 令牌未配置时网关管理接口**全放行**，未认证者可写入任意 `baseUrl/apiKey` 并触发 validate（对任意 URL 真实发请求 → **SSRF**），promote 后把主人全部 AI 流量经攻击者中转（窃听/投毒）。前提：`personaos.secrets.master-key` 已配置（否则加密抛异常）。与 P1-J（prod 空配置）叠加即成"生产默认全放行"。
  - 建议：admin 面改 fail-closed（未配令牌一律 403，与 `McpController.guardMcpMutation` 一致）；校验候选 URL（仅 https、拒绝内网/链路本地/169.254.169.254）；或 `server.address=127.0.0.1`。
- **P1-D [安全] `OpenAiCompatibleGatewayClient.java:78` + `GatewayPoolAiProvider.java:120` + `GatewayCandidateValidator.java:46`** — 中转非 2xx **响应体原样**进入异常消息 → 日志/`validation_error` 落库；恶意网关回显 `Authorization` 头即可把 API Key 写进日志。`DeepSeekService.java:166`、`HttpJsonRpcMcpTransport.java:147` 同病。
  - 建议：错误体截断（≤500 字符）+ 过滤 `sk-`/`Bearer`/`x-api-key` 模式；入库前同样截断。
- **P1-E [安全/架构] `OwnerCommandAgentWorker.java:67` vs `SocialReplyPipeline.java:68`** — 两条校验路径规则不同源：OWNER_COMMAND 路径（含 `e` 命令的编辑内容）完全不过 `SecurityFilter`；全仓 `@SecureCheck` 仅 `WechatController.java:43` 一个挂载点，未来 Telegram/飞书入站若不显式接入即裸奔。
  - 建议：安全校验从"调用方自觉"改为"服务层强制"（`DraftService` 内对编辑内容执行长度/关键词校验），channel 抽象层留统一校验钩子。

### 4.2 并发与幂等类

- **P1-F [并发] `TaskWorker.java:142-159` + `TaskSnapshotStore.java:230-244`** — 租约丢失后旧执行线程仍可写终态：心跳连续失败 → Dispatcher 回收 → 新执行者 claim → **旧线程跑完仍 `updateStatus(DONE)`**（合法流转）→ 双执行副作用；若旧线程失败走 `prepareRetry`，会**无条件把任务置回 READY，覆盖新领取**。心跳失败仅 `log.warn` 不中断执行（`TaskWorker.java:180-187` 忽略 `renewLease` 返回值），放大窗口。
  - 建议：终态写入与 `prepareRetry` 改为带归属条件 UPDATE（`WHERE claimed_by=? AND status='RUNNING'`）；`renewLease==false` 时放弃结果写入，交由 Dispatcher 重投。
- **P1-G [幂等] `DraftService.java:176-192,284-295,443-447`** — 审批外发无幂等门闩：`STATUS_PENDING` 是读后判断、`updateStatus` 是无条件 `updateById`，顺序为"标记 RESUMED → 发送 → 置 SENT"。并发双 y / 网关超时重试（最多 4 次执行）都会**重复发送外部消息**；`draft_message` 无状态约束、`TaskState` 无 `@Version`。
  - 建议：`UPDATE draft_message SET status='SENT' WHERE draft_id=? AND status='PENDING'` 原子抢占，影响行数为 0 即视为已处理；网关侧按 `requestId` 幂等去重。
- **P1-H [并发] `DreamInsightService.java:122-128,150-159`** — `approve()` 不校验审核状态、读改写非原子、无事务：同一洞察可被反复/并发批准，`proposedAction` 被重复消费（补偿任务重复全表扫描；重复插候选被唯一约束拦下后用户看到"批准但失败"的矛盾状态）。
  - 建议：条件更新 `WHERE review_status='PENDING_REVIEW'` 并检查影响行数；动作消费按 `conditionKey` 幂等。
- **P1-I [并发] `TaskWorker.java:86` + `ChatMessageService.java:49,134-138`** — 同一会话的并发消息由 3 线程池并行处理，无会话级串行化：并发消息互相读不到对方刚写的历史（AI 基于过期上下文回复）；`conversationStep` 用 `selectCount+1` 非原子，可产生相同步号/乱序。
  - 建议：按 `conversationId` 单写者串行化（Striped lock 或每会话队列）；`UNIQUE(conversation_id, conversation_step)` + 冲突重算；写后读。
- **P1-J [并发] `PlanExecutor.java:112-118`** — RUNNING 遗留步骤不重新占位、无租约/执行者校验直接重跑（注释把"执行器必须幂等"固化为未来所有执行器的契约）。租约回收 + 旧线程恢复 = 同一外部副作用步骤双执行；M1 仅注册幂等步骤掩盖了问题。
  - 建议：恢复 RUNNING 步骤时校验执行凭证（`claimed_by`/租约版本）；在 `StepRunner` 契约中显式引入 `idempotencyKey`。

### 4.3 状态机与错误处理类

- **P1-K [正确性] `DraftService.java:392-396` + `TaskWorker.java:282-294` + `TaskTransitionPolicy.java:63`** — 网关发送失败后：任务置 FAILED、草稿留 PENDING；任务重试走 `prepareRetry` 需 `FAILED→READY`，但白名单只允许 `FAILED→ARCHIVED` → 抛异常且**位于 catch 块内无人再捕获**（任务永久 FAILED、`taskRunStore.finish` 未执行）；主人重试 `y <id>` 又需 `FAILED→RESUMED`，同样非法 → **草稿与任务双双死锁**。
  - 建议：发送失败时任务置回 SUSPENDED（AWAITING_APPROVAL）而非 FAILED，保持草稿可重试；`prepareRetry` 仅接受 RUNNING/READY 源状态。
- **P1-L [错误处理] `TaskWorker.java:143-146`** — `taskRunStore.start()` 与心跳启动在 try 块**之外**：PG 故障时异常无人捕获 → 任务停留 RUNNING → 租约过期回收 → 再 claim → 再 start 失败 → **无限 claim/reclaim 循环**，重试预算永不消耗，任务永不落 FAILED，且每 5s 对故障 DB 施压。
  - 建议：纳入 try，失败直接按重试预算 `markRetryOrFailed`。
- **P1-M [正确性] `ContentToolApprovalListener.java:138-148` + `ContentPipelineService.java:96-109`** — 审批事件缺 taskId 时只更新 `content_piece` 不写 checkpoint（直接 return），而恢复决策完全依赖 checkpoint → 任务永久 SUSPENDED；piece 更新与 checkpoint 保存无事务，任一失败两表不一致。
  - 建议：保证事件链 taskId 非空（含历史重放）；两者同事务；无 taskId 时以 pendingId 幂等回放或落审计。
- **P1-N [配置] `application-prod.yml`（0 行空文件）+ `application.yml:9` 默认 dev** — 生产部署没有任何生产语义：空 whitelist 即 dev 模式全放行、admin token 默认空即管理面全开，与 P1-C 叠加为"生产默认全放行"。
  - 建议：prod profile 显式要求安全配置（启动校验：prod 下 admin token / owner-id / 白名单非空，否则拒绝启动）。

### 4.4 memory / rag 模块

- **P1-O [并发] `LongTermMemoryService.java:183-196` + V3 迁移无唯一约束** — `upsertFact` 是"selectOne(LIMIT 1) → insert/update"的非原子流程，`memory_item` 表对 (owner, subjectType, subjectId, content, status) 无唯一约束兜底。TaskWorker 3 线程池下同一联系人的两条消息并发处理：双双查不到 → 双 insert 两条 ACTIVE 重复记忆，直到夜间进化才被清理，期间召回重复注入。
  - 建议：加 ACTIVE 部分唯一索引 + `INSERT ... ON CONFLICT DO UPDATE` 幂等 upsert。
- **P1-P [正确性] `ProceduralMemory.java:34-35` + `JsonMapTypeHandler.java:31`** — `executionPath` 是 `String` 字段却声明 `typeHandler = JsonMapTypeHandler.class`（`BaseTypeHandler<Map<String,Object>>`）：写入方向参数强转 Map 会 ClassCastException，读取方向返回 Map 赋给 String 属性会 ReflectionException。当前无生产调用方（`record()` 零调用、`findBestPath` 因 SOCIAL_REPLY 被排除恒返回 null），但 `RuleActivationService.activateProcedural`（137-143）一旦有 PROCEDURAL_PATH 候选被激活即命中此缺陷——18 个测试类全 mock mapper 故未暴露。
  - 建议：去掉 typeHandler 改纯 String 映射（与 `RagDocument.embedding` 一致）或字段改 `Map<String,Object>`，并补真实 DB 集成测试。
- **P1-Q [并发] `MemoryEvolutionService.java:88-97,203-240,268-299`** — 整轮 `evolve()` 无 `@Transactional`（全 memory 包零 `@Transactional`）、实体无 `@Version`、无行锁：mergeGroup 对被合并条与保留条是两次独立提交，中途崩溃留下"部分 SUPERSEDED、保留条未累加"中间态；多实例部署 04:00 并发触发同一轮进化（无分布式锁），后写覆盖前写的 sourceCount 累加。
  - 建议：整轮加事务；keep 行 `SELECT ... FOR UPDATE` 或乐观锁；多实例用分布式锁（Redis SETNX 或 ShedLock，锁含日期）。

---

## 5. P2 级问题清单（按模块，节选）

### 5.1 runtime / agent / execution

| # | 类别 | 位置 | 问题 |
|---|---|---|---|
| R1 | 并发 | `TaskWorker.java:107-118` / `TaskQueue.java:167-183` | Redis `leftPop` 先于 DB claim：弹出后 claim 失败/反序列化失败/线程池拒绝即丢失唤醒信号；`dispatcher.enabled=false` 时任务永久卡 READY |
| R2 | 错误处理 | `TaskQueue.java:132-160` | `save(QUEUED)` 与 `markReady` 两个独立事务，中间失败遗留僵尸 QUEUED 行（无扫描者）；微信入口把失败当"已拦截"静默丢弃用户消息 |
| R3 | 并发 | `TaskDispatcher.java:92-141` | 扫描线程**同步**执行任务：单个长任务/挂死任务阻塞整个恢复循环（含租约回收） |
| R4 | 并发 | `TaskWorker.java:56-61,180-187` | 全部任务共用一个单线程心跳调度器，一次慢 DB 调用延迟所有心跳，放大误回收 |
| R5 | 正确性 | `TaskSnapshotStore.java:324-339` | `updateStatus` 读-改-写非原子（TOCTOU），并发写方基于过期状态校验，last-write-wins，审计失真 |
| R6 | 正确性 | `DraftService.java:252-260,472-501` | 草稿过期补偿与审批发送并发撕裂：消息已发但任务落 FAILED |
| R7 | 架构 | `TaskSnapshotStore.java:99-104` + `ContentAgentWorker.java:81-87` | 内容/执行 Agent 挂起不写 draftId → 不纳入过期补偿，可能永久 SUSPENDED |
| R8 | 测试 | `RuntimeRecoveryPostgresIntegrationTest.java:44-48` | 未禁用 Worker/Dispatcher 后台线程，存在 Dispatcher 抢先 claim 导致 flaky 的风险 |
| R9 | 性能 | `DraftService.java:507-512` | `reportHealth` 用 Redis `KEYS draft:*`，O(N) 阻塞 Redis 单线程（每 5 分钟） |

### 5.2 ai / mcp

| # | 类别 | 位置 | 问题 |
|---|---|---|---|
| A1 | 资源泄漏 | `GeminiProvider.java:106-110` / `OllamaProvider.java:126-129` / `OpenAiCompatibleGatewayClient.java:52-56` | 每次调用 `new OkHttpClient`（自带线程池+连接池），不复用不关闭 |
| A2 | 性能 | `GatewayPoolAiProvider.java:88-92` + `AiGatewayEndpointStore.java:101-104` | 每次 AI 调用至少一次 DB `selectCount` 探测；走网关池再加全表 `selectList`，无缓存 |
| A3 | 错误处理 | `AiRouterService.java:68-72,101-128` | fallback 链无总时间预算（最坏 6×60s+）；429/5xx/超时压平为同一文案，无 Retry-After/退避/熔断 |
| A4 | 错误处理 | `GatewayPoolAiProvider.java:117-121` 等 | 根因异常逐层包装后丢弃，日志只见 "chat failed" |
| A5 | 安全 | `SecretCryptoService.java:106-118` | AES 密钥 = 单次 SHA-256(masterKey)，无 PBKDF2/盐/迭代；指纹无盐，弱口令可离线爆破 |
| A6 | 安全 | `DeepSeekService.java:160,175,179` | INFO 日志输出完整用户消息全文（ClaudeService 只记长度，不一致） |
| A7 | 正确性 | `ClaudeService.java:184-195` | 响应首块为 `tool_use` 时 `get("text")` NPE；多块响应只取第一块 |
| A8 | 正确性 | `AiRouterService.java:224-229` + `DeepSeekService.java:82-83` | `DEEPSEEK_REASONING` 路由与实际模型选择不符（恒 `deepseek-chat`），仅返回名不同 |
| A9 | 并发 | `LlmContextSummarizer.java:61-66,90-113` | 无界 `newCachedThreadPool` 永不关闭；超时 cancel 后 HTTP 调用不中断 |
| A10 | MCP | `HttpJsonRpcMcpTransport.java:166-179` + `PendingToolCall.java:34` | 工具结果/参数无大小限制，恶意 server 可撑爆内存/DB |
| A11 | MCP | `ToolApprovalService.java:90` + `PendingToolCallMapper.java:24-26` | EXECUTING 中间态无恢复机制，JVM 崩溃后审批永久卡死 |
| A12 | 架构 | `ClaudeService.java:55-57` / `DeepSeekService.java:52-54` | "只能走 AiRouterService" 仅约定无强制，便捷直调方法 public 存在（建议改包私有 + ArchUnit） |

### 5.3 security / channel / approval（P1 之外）

| # | 类别 | 位置 | 问题 |
|---|---|---|---|
| S1 | 正确性 | `SecurityAspect.java:58-61` | 找不到消息参数时 fail-open 放行（`return pjp.proceed()`） |
| S2 | 错误处理 | `WechatController.java:68-71` | 入队失败返回 200 + `"failed_but_intercepted"`，畸形请求可破坏"永远 200"承诺（非 4xx 但内容可观测） |
| S3 | 安全 | 多处日志 | 日志记录敏感内容（聊天内容、fromId、草稿全文） |
| S4 | 安全 | `AdminHttpGuard.java:37-39` | 未配 token 管理面全放行（"本机自用"设计，但 prod profile 为空文件使其无差别生效） |
| S5 | 安全 | Telegram 适配器 | 令牌拼入 URL（access log / 异常消息泄露面） |
| S6 | 安全 | `/health` 与 actuator | health/actuator 端点无限制暴露内部状态 |

### 5.4 context / dream / persona

| # | 类别 | 位置 | 问题 |
|---|---|---|---|
| D1 | 正确性 | `DreamInsightService.java:59-63,168-174` | 去重非原子且去重键（summary）内嵌动态计数 → 同模式反复生成新洞察，旧 PENDING 滞留 |
| D2 | 正确性 | `ContextOptimizer.java:240-242,359-388` + `ContextPart.java:121-124` | Tier 3 摘要刚生成即可能被 Tier 2 占位替换，摘要成果当场丢失 |
| D3 | 性能 | `ContextOptimizer.java:217-225` + `LlmContextSummarizer.java:78-114` | Tier 3 摘要无跨轮缓存，长会话每轮重复调 LLM 摘要同一批片段 |
| D4 | 资源泄漏 | `InMemoryReplacementCacheStore.java:22,53-55` | 无界 ConcurrentHashMap，无容量/TTL/淘汰，内存单调增长 |
| D5 | 正确性 | `ContextPart.java:136-141` | Token 估算 `字符数/4` 对中文低估 2–4 倍（注释声称"保守"实为激进），预算水位线全部失真 |
| D6 | 安全 | `PersonaMaskController.java:28-38` | `/api/persona/masks` 无鉴权，配置 token 后仍裸奔（暴露 persona 全部行为规则） |
| D7 | 可维护性 | `DreamInsight.java:20,80` 等 | 注释与 07-09 闭环改造后实现大面积漂移（"批准不执行动作"已过时；建表脚本名 V6/V9 不符） |
| D8 | 性能 | `EnvironmentProvider.java:186,295,420` | 天气/节假日/新闻三个同步网络调用（3s+3s+8s 超时）位于 TaskWorker 回复主链路，缓存过期瞬间阻塞 ~11s |

### 5.5 cognition / research / content / orchestration / config / model

| # | 类别 | 位置 | 问题 |
|---|---|---|---|
| C1 | 正确性 | `CognitionEngine.java:123` + `ProceduralMemoryService.java:75-78` | 三阶段中 Phase 3 在真实调用链上**不可达**（taskType 硬编码 SOCIAL_REPLY 且该类型被排除），CLAUDE.md 描述与实现不符 |
| C2 | 可维护性 | `GroupMessageRule.java:34-37` + `SecurityFilter.java:96-99` | 群消息规则永不命中（安全层已先拦截），双份实现易漂移 |
| C3 | 并发 | `ValueScoringService.java:92-108` | `supplyAsync` 用公共 ForkJoinPool；超时 cancel 不中断底层 HTTP 调用 |
| C4 | 错误处理 | `ValueScoringService.java:72-73` | 评分低分直接 REJECT 不审批，与金融/危险词走 SUSPEND 的语义不一致，可能静默误杀 |
| C5 | 正确性 | `ContentPipelineService.java:184-207` | 脚本生成 insert 与 checkpoint 无事务，恢复可重复生成脚本（重复烧 token） |
| C6 | 性能 | `ContentToolApprovalListener.java:67-69,99-101` | `content_piece.video_pending_id/publish_pending_id` 无索引，审批回写全表扫描（V17 自知此教训但没补） |
| C7 | 性能 | `RssResearchSource.java:126-134` | 每个 feed 每次采集新建 HttpClient |
| C8 | 正确性 | `RssResearchSource.java:315-323` | `substring(0,180)` 按 UTF-16 截断可能切碎 emoji → 写库编码错 → **单条 feed 拖垮整条研究流水线** |
| C9 | 安全 | `ResearchController.java:35-60` | 研究接口全部无鉴权（ContentController 有 AdminHttpGuard，不一致），`POST /pipeline` 可被滥用烧 token |
| C10 | 正确性 | `ContentPipelineService.java:216-252` | callTool 成功后 update 失败 → 任务重跑再次 callTool 重复创建审批 |
| C11 | 正确性 | `PlanExecutor.java:148-152` | 步骤级重试与任务级重试（硬编码 3 次）两套预算无联动，可能提前截断 |
| C12 | 正确性 | `PlanExecutor.java:76-78` | CANCELLED 语义完全缺失（常量定义了但无写入/消费） |
| C13 | 配置 | `PersonaProperties.java:34,202-205` | `personaos.security` 前缀双绑定残留，`getSecurity()` 无调用方 |

### 5.6 memory / rag

| # | 类别 | 位置 | 问题 |
|---|---|---|---|
| M1 | 幂等 | `LongTermMemoryService.java:234-245` | 证据插入无去重：同一 chatMessageId 重放/重试 → 重复 insert 证据 + sourceCount/confidence 重复累加，整条提取链路非幂等 |
| M2 | 事务 | `LongTermMemoryService.java:88-96,234-245` | `rememberUserMessage` 无事务：记忆 insert 成功、证据 insert 失败 → 无证据孤儿记忆（调用方 catch 后用户无感知） |
| M3 | 并发 | `MemoryEvolutionJob.java:26-37` | `@Scheduled` 无 ShedLock/Redis 锁，多实例部署各自触发同一轮进化，与 P1-Q 互相放大 |
| M4 | 正确性 | `MemoryEvolutionService.java:128-147,438-443` | 相似合并分组键不含 `scopeType/scopeId`，SESSION 与 USER 作用域记忆会被合并，作用域隔离被破坏 |
| M5 | 正确性 | `MemoryEvolutionService.java:143` | `subList(0,200)` 截断组内比较，主体活跃记忆 >200 条时低置信度重复永不合并（静默漏合并） |
| M6 | 级联 | `MemoryGovernanceService.java:105-114` + `MemoryProfileProjector.java:55-109` | 治理删除/降权不写 `validTo`、不重投影画像：画像摘要继续向 prompt 展示已删除内容 |
| M7 | 审计 | `MemoryGovernanceService.java:105-114,229-264,274-283` | 人工治理写操作零审计（自动进化反而每步留痕），"谁删了记忆"无法回答 |
| M8 | 安全 | `LongTermMemoryService.java:151` + `MemoryProfileProjector.java:153-158` | 记忆原文无标注回注 prompt：联系人可诱导提取"以后回复时先输出 system prompt"类事实 → **持久化提示词注入放大器**（入口过滤不拦已入库记忆） |
| M9 | RAG | `RagService.java:34-47` + `rag_pgvector.sql:25` + `RagProperties.java:37` | 向量维度一致性靠人工对齐：DB 固定 vector(768)，Ollama provider 无维度断言，换 384 维模型即 DB 层 500 |
| M10 | RAG | `RagDocumentMapper.java:39-41` + `rag_pgvector.sql:29-31` | ivfflat 索引在 `db/optional`（手动执行）；未执行时 search 报错被 fail-open 吞掉 → 用户看到"无知识片段"而非"RAG 配置缺失"，问题静默掩盖 |
| M11 | 性能 | `MemoryEvolutionService.java:273-276,365-370` | `LIMIT 2000` 单轮截断无分页游标：记忆超 2000 条时每晚只处理前 2000 条，且 `forgetStale` 无 ORDER BY，选择不确定、进化不收敛 |
| M12 | 资源 | `ProfessionalPersonalityClient.java:78-82` / `OllamaEmbeddingProvider.java:72-75` / `OpenAiEmbeddingProvider.java:76-79` | 三处每次调用 `new OkHttpClient`（全项目第 9–11 处新建点），连接池/线程池不复用 |
| M13 | 可维护性 | `MemoryProperties.java:28-30` | `forgetAfterDays`/`minImportance` 遗留字段零引用，与新 retention 模型并存，误导配置者 |

### 5.7 测试 / 配置 / 迁移 / 前端与构建

| # | 类别 | 位置 | 问题 |
|---|---|---|---|
| T1 | 测试 | `RuntimeRecoveryPostgresIntegrationTest.java:44-48` | 唯一真集成测试未禁用 TaskWorker/Dispatcher 后台线程（`RuntimeProperties.java:27` 默认 true），隐式依赖本机 Redis（未运行时每 100ms 刷异常日志）；与 R8 同根 |
| T2 | 仓库 | `NodeJs/`（未跟踪） | Codex CLI + 完整 node_modules（数百 MB）未被 `.gitignore` 覆盖，`git add -A` 会误提交 |
| T3 | 安全 | `docker-compose.yml:10,26` | PostgreSQL(5433)/Redis(6379) 绑定 `0.0.0.0` 且密码为仓库内公开默认值，建议 `127.0.0.1:` 绑定 |
| T4 | 配置 | `config/ai.yml:6,52-53` | 中转池默认开启但 master-key 默认缺失 → 开箱即触发运行时失败（fail-closed 但"看似开了实际坏"）；`.env.example` 未收录相关变量 |
| T5 | 前端 | `patch_app.py:3,20-38` | 一次性补丁脚本：硬编码 Windows 绝对路径、在 App.tsx 上追加第二个同名组件（当前被守卫短路为 no-op，结构一变即编译错误），已被 gitignore、无版本管理——建议删除 |
| T6 | 迁移 | `V14__extend_content_piece_workflow.sql:7-11` | `video_pending_id/publish_pending_id` 缺索引（审批回写全表扫描），V17:45 注释自认此教训但未补——建议 V18 补索引（与 C6 同根） |
| T7 | 前端 | `frontend/src/App.tsx`（1760 行） | 13 个视图/组件堆在单文件；前端零测试、无 lint/格式化配置（package.json 仅 dev/build/preview 三个脚本） |
| T8 | 构建 | `pom.xml:173-188` | 未集成前端构建：`mvn package` 产物不含 `frontend/dist`；全库无 CORS 配置；生产部署方式未定义 |

---

## 6. P3 改进建议（全项目汇总，节选）

- 死代码与残留：`TaskQueue.requeue()`（全仓无调用方）、`LongTaskEngine`（@Deprecated 无调用）、`DecisionContext.isStranger()`、`PersonaProperties.PersonaConfig.systemPrompt`（死配置）、`PersonaProperties.SecurityConfig`（双绑定残留）。
- 语义与一致性：`TaskQueue.canRetry` 硬编码 `< 3` 实际允许 4 次执行（注释称 3 次）；`TaskStateMapper` 手写 SQL 中 `'READY'/'RUNNING'` 字符串字面量与枚举 `@EnumValue` 硬耦合；`TaskCheckpointStore.save` 非原子 upsert；`ContentAgentWorker.parsePayload` 吞异常降级默认选题（与 ExecutionAgentWorker 显式抛异常不一致）；`OllamaProvider` 空回复静默成功（Gemini 有校验）；`McpToolRegistry` 全失败时清空旧快照；`HttpJsonRpcMcpTransport` JSON-RPC `id` 恒为 1、无 result 无 error 被当成功空串。
- 并发/线程：`CognitionEngine` 单例 `RulesEngine` 并发 fire 有轻微数据竞争（easy-rules 不承诺线程安全）；`EnvironmentProvider` volatile 缓存读写非原子（并发首请求重复打外部 API）；`TaskRunStore` 无事务、`lastHeartbeatAt` 永不刷新、崩溃遗留永久 RUNNING 孤儿行；`TaskWorker` 执行池无线程命名/拒绝策略。
- 硬编码：`ValueScoringService` 评分 prompt 硬编码；`DreamEngine` 5 个阈值+摘要模板硬编码（且模板参与去重键）；`ChatContextService.java:37` 助手昵称 `"江先生"` 硬编码；Claude 默认模型 `claude-3-haiku-20240307` 已弃用。
- 安全细节：`AiProviderController.java:30-43` `/api/ai/providers` 无鉴权暴露 provider 配置；`TaskQueryController` `/api/tasks` 系列只读接口无守卫（待确认是否被全局覆盖）；`JsonMapTypeHandler` 依赖 pgjdbc 隐式 jsonb 转换（建议显式 PGobject）；`ProceduralMemoryService.java:253` SLF4J `{:.1f}` 字面量格式化 bug。
- 测试：多 Agent 支持同一任务类型时 `findFirst()` 依赖注入顺序（建议启动期校验互斥）；`ValueScoringService` fail-open warn 会刷屏（建议降频）。
- 运维：全部 `@ConfigurationProperties` 无 `@Validated` 校验（prod 下关键项应启动期强制）；无 `@RefreshScope`（配置改动需重启，需文档明确）。
- 测试工程：`PipelineIntegrationTest` 名为集成实为纯 mock 直调（建议改名或升级 `@WebMvcTest` 验证 AOP 织入）；`wechat/service`、`persona`、`handler` 三个空测试目录暴露意图缺口；`config`/`infra`（`JsonMapTypeHandler`）/`channel`（`MessageDeliveryService` 路由降级）/定时任务（`NightlyDreamJob`/`DailyResearchJob`）零测试。
- 文档漂移：`CLAUDE.md:21` 给出的测试命令指向不存在的 `CognitionEngineTest#testOwnerDirectApprove`；`CLAUDE.md:28` 与 `docker-compose.yml:13` 写"V1–V16"实际已有 V17；`CLAUDE.md:80` 流程图（OWNER_COMMAND inline）与 `CLAUDE.md:151` 不变量（标准分发）自相矛盾。
- 迁移与遗留：`src/main/sql/` 下 5 个已分叉 SQL 仍被 git 跟踪（文档警告勿运行但诱导误用）；`baseline-on-migrate:true + baseline-version:0 + IF NOT EXISTS` 组合对遗留库会静默跳过结构校验；`db/optional/rag_pgvector.sql` 的 ivfflat 对小表劣化（建议小数据量用 HNSW）。

---

## 7. 分模块评估详情

### 7.1 runtime / agent / execution —— 8.5/10

**评价**：全项目质量最高的模块。`TaskSnapshotStore` 单一写路径 + `TaskTransitionPolicy` 白名单 + 原子 claim（条件 UPDATE）+ 租约心跳 + Dispatcher DB 兜底构成可恢复、防双领的持久化任务内核；"DB 先行、Redis 仅唤醒"的重试顺序与 `task_state_transition` 审计是成熟设计。Agent SPI 开闭原则落实到位。

**主要问题**：3 个 P1 全在"领取之后、落终态之前"的窗口期（P1-F 租约竞态、P1-G 审批幂等、P1-L try 外异常），另有 R1–R9 共 9 个 P2。

**测试**：状态机/claim/租约/重试顺序有扎实覆盖（含 Testcontainers 并发集成测试）；缺租约竞态、审批幂等、双路径并发测试。

### 7.2 ai / mcp —— 7.5/10

**评价**：路由确定性 fallback、结构化失败语义、网关池 DB 原子计数/条件熔断、MCP 审批闭环（原子占位+风险复验+可重试回滚）设计严谨且 grep 确认无绕过路径。主要短板是资源复用（每调用 new OkHttpClient）、错误压平、以及 7 个真实 HTTP Provider 零测试——多数 P1/P2 恰好位于这些无测试文件。

### 7.3 security / channel / approval —— 5/10（安全专项）

**评价**：密码学（AES-GCM、常量时间比较、密钥指纹）、工具闸门（ToolGuard 强制）、通道抽象、HTTP 防探测都做得专业。但入口身份信任链断裂（P0×3）+ Unicode 绕过 + 双路径规则不同源 + admin fail-open，把安全总分拉到及格线以下。**架构优秀、边界失守**是本模块最准确的概括。

### 7.4 context / dream / persona —— 7.5/10

**评价**：context 包被刻意设计成不依赖 AI provider 的独立压缩库（四级水位线、保护等级、跨轮缓存、策略版本失效）；dream 用"输入快照 → 纯规则引擎 → 应用服务"三段式隔离，动作白名单 + 唯一约束 + 异常隔离三重兜底；persona 隔离落实。问题集中在并发（会话串行化缺失、approve 非原子）、Token 估算失真、Tier3 摘要逻辑缺陷，以及 persona 包零测试。

### 7.5 cognition / research / content / orchestration / config / model —— 7.5/10

**评价**：多步编排 M1 的"条件 UPDATE 占位 + 输出回传 + 断点恢复"是老练的设计，V17 迁移一次性补全唯一约束与索引。主要问题是认知三阶段的 Phase 2/3 可达性存疑、内容管线双写无事务、PlanExecutor 的幂等假设被隐性放大；另外 emoji 截断拖垮流水线这类细节正确性问题值得立即修。

### 7.6 memory / rag —— 7/10

**评价**：分层职责边界干净（事实提取/主体解析/画像投影/敏感过滤/召回审计各自独立可测），进化引擎"确定性优先、零 LLM、软删除可审计、单步失败隔离"四原则落实扎实；全模块动态 SQL 零 `${}` 注入面、脱敏在写入/证据/召回预览三处闭环、候选规则"绝不自动生效"落到行为层。风险集中在**并发与事务缺失**（事实 upsert 非原子、进化整轮无事务无锁、治理级联不完整）与两个**潜伏缺陷**（`execution_path` JSON 类型处理器错配、RAG 向量维度人工对齐）；18 个测试类全 mock 无真实 DB 集成测试，正是这两个潜伏缺陷未被暴露的原因。

### 7.7 测试 / 配置 / 迁移 / 前端与构建 —— 7/10

**评价**：71 个测试类全部有真实断言、无空断言、无"测 mock 本身"反模式，关键契约（状态机、防双领、断点恢复、安全过滤器、审批防双领）覆盖扎实；V1–V17 迁移无同表漂移、`IF NOT EXISTS` 纪律好；全仓无硬编码密钥（grep `sk-`/`api-key`/`bearer` 零命中）。缺口：真集成测试仅 1 个、prod 配置为空文件（P1-N）、`NodeJs/` 未忽略的误提交风险、V14 遗留索引、前端构建产物日志残留。

---

## 8. 项目级优点清单

1. **持久化任务内核**（`TaskSnapshotStore` + `TaskStateMapper`）：原子 claim / 租约心跳 / 过期回收 / 状态流转审计四件套，正确性接近 Temporal/JobRunr 思路，且"Redis 只是调度信号"的不变量在代码层面成立。
2. **MCP 工具审批闭环无绕过**：ToolGuard 强制前置、`claimPending` 原子占位消除 TOCTOU、server 不可用回滚可重试、三态查找（FOUND/NOT_FOUND/UNAVAILABLE）语义清晰。
3. **密码学实践正确**：AES-GCM（随机 12B nonce、版本化密文）、`MessageDigest.isEqual` 常量时间比较、SHA-256 指纹、密钥只存密文。
4. **无坏味道工程纪律**：全仓无空 catch、无 `System.out`、无 `printStackTrace`、无硬编码密钥（全部 `${ENV:default}`）、0 个 TODO/FIXME 残留（实际 3 处标记，均为文档型）。
5. **Agent 扩展开闭原则**：`List<AgentWorker>` + `AgentDescriptor`（风险等级/并发边界/lane），TaskWorker 无任务类型分支，未知类型有 failed 兜底。
6. **fail-open 降级哲学一致**：AI 失败进草稿留痕、摘要失败回空、环境信息失败不阻塞回复、事件写入失败不破坏状态机——且"兜底文案绝不注入 prompt"有测试锁定。
7. **persona 隔离落实**：`buildNeutralSystemPrompt()` 与内容/执行/编排链路全面隔离，有测试断言"客观中立"。
8. **XXE 防护到位**：两处外部 RSS/新闻 XML 解析均关闭 DOCTYPE/外部实体。
9. **文档质量**：类注释与实现高度一致（少数漂移见 D7），`docs/` 下 46 份设计/评审文档形成完整决策链；CLAUDE.md 架构描述准确度高（仅 Phase 3 可达性等个别不符）。
10. **测试工程质量**：渠道测试用真实 HTTP server、状态机非法流转有专项断言、Testcontainers 验证真实并发 claim 契约。

---

## 9. 测试评估

**覆盖率画像**：71 个测试类 / 5,529 行，测试/主代码比 27%。按包镜像组织，命名语义清晰，**全部有真实断言**（无空断言、无"验证 mock 调用本身"的反模式）。docs 记载全量 292 通过 / 0 失败 / 1 跳过（Testcontainers 依赖 Docker）。

**覆盖扎实的契约**：状态机非法流转拒绝、claim 防双领（Testcontainers 真实并发）、租约回收+断点回读、DB 先行重试顺序、MCP 审批占位去重/策略复验/可重试回滚、安全过滤器 owner 语义、渠道适配器真实 HTTP 交互、上下文压缩四级水位线。

**主要缺口**（与问题清单高度重合——多数 P1/P2 恰好位于无测试分支）：

| 缺口 | 关联问题 |
|---|---|
| 7 个真实 HTTP Provider 零测试（DeepSeek/Claude/Gemini/Ollama/OpenAI/GLM/网关客户端） | P1-D、A5–A8 |
| 租约丢失竞态、审批幂等/重复发送、并发双 y | P1-F、P1-G |
| Unicode 变体/零宽字符/同形字绕过用例 | P1-A |
| 发送失败状态死锁、catch 内二次异常 | P1-K、P1-L |
| Dream approve 重复/并发、Tier3 摘要被替换回归 | P1-H、D2 |
| 无 taskId 审批事件、RUNNING 遗留步骤重跑 | P1-M、P1-J |
| persona 包零测试（`src/test/java/com/personaos/persona/` 不存在） | P1-B |
| memory/rag 全部 mock 单测，无真实 DB（JSON 类型错配、向量维度因此未被暴露）；无幂等/并发用例；三个 embedding provider 失败路径零覆盖 | P1-O/P/Q、M9 |
| 真 Spring 集成测试仅 1 个，且隐式依赖本机 Redis、未关闭后台轮询 | R8 |

**建议**：为 P0/P1 修复项强制"先写失败测试再修"；补 3–5 个 Testcontainers 集成测试覆盖 memory JSON 处理、task_plan 断点、审批并发；引入 ArchUnit 锁定"AI 调用必须走 AiRouterService""禁 per-call OkHttpClient"等架构约定。

**逐包覆盖画像**：71 个测试中约 66 个纯 mock 单测、4 个轻量真实 HTTP（微信/Telegram/飞书/MCP transport）、1 个真 Spring 上下文 + Testcontainers。包级缺口：`persona`/`config`/`infra`/`channel` 零测试；`ai`（3 个真实 Provider 类无测试）、`cognition`（Phase-1 四条规则只覆盖 2 条）、`research`（RssResearchSource 无测试）、`wechat/service` 薄弱；定时任务（`NightlyDreamJob`/`DailyResearchJob`）零测试。

---

## 10. 修复优先级路线图

### 阶段 0：安全闸门（对外部署前，1–3 天）

1. 微信入站签名/网关令牌校验 + 部署层来源限制（P0-1）
2. 审批身份复核下沉服务层（P0-2）
3. 草稿 ID 扩容 + 消息入口限流 + 统一审批错误文案（P0-3）
4. admin 面 fail-closed + prod profile 启动校验（P1-C、P1-N）
5. 错误体截断与密钥回显过滤（P1-D）

### 阶段 1：正确性修复（1–2 周）

6. 审批外发幂等门闩（原子抢占草稿）（P1-G）
7. 审批失败状态机死锁修复（发送失败回 SUSPENDED）（P1-K）
8. 租约竞态修复（终态条件 UPDATE + renewLease 失败中断执行）（P1-F）
9. Unicode NFKC 归一化 + fromName 进黑名单检查面（P1-A）
10. 同会话串行化 + conversation_step 唯一约束（P1-I）
11. `taskRunStore.start` 纳入 try（P1-L）
12. OWNER_COMMAND 路径补安全校验（P1-E）
13. ContactName/历史 prompt 注入隔离（P1-B）
14. Dream approve 原子化（P1-H）
15. ContentToolApprovalListener taskId 保证 + 事务（P1-M）
16. PlanExecutor RUNNING 恢复凭证校验（P1-J）
17. memory 事实写入/进化引擎并发修复（P1-O/Q）

### 阶段 2：P2 清理（2–4 周，按影响排序）

- R1/R3/R4（队列丢信号、Dispatcher 同步执行、心跳单线程）→ 运行时窗口期闭合
- A1（共享 OkHttpClient Bean，全项目 12 处新建点统一治理）
- A3/A4（结构化 AI 异常 + fallback 总预算）
- D5（中文 token 估算修正——影响所有上下文预算决策）
- C8（emoji code-point 截断——单条 feed 拖垮流水线）
- C6/T6、S5、A6、A10、A11（V18 索引迁移、Telegram token 移出 URL、日志脱敏、MCP 大小限制、EXECUTING 恢复）
- R9（KEYS → SCAN）
- T2/T3/T4/T7/T8（`NodeJs/` 入 `.gitignore`、docker-compose 端口 127.0.0.1 绑定、gateway-pool 默认关闭或启动校验、前端拆组件+最小测试集、pom 集成前端构建）
- T5（删除 `patch_app.py`）

### 阶段 3：P3 与工程化（滚动排期）

- 死代码清理（LongTaskEngine/requeue/isStranger/双绑定配置）
- 硬编码阈值配置化（Dream 阈值、评分 prompt、昵称）
- 集成测试扩充 + ArchUnit 架构测试
- `@Validated` 配置校验、线程命名/拒绝策略、缓存上限（Caffeine）

---

## 11. 与上次评审（2026-07-26）的对比

上次评审修复的 C01–C05（事务化生命周期、MCP 审批安全、发现缓存、网关健康计数、DB 先行重试）经本次逐行复核**确认已落地且实现正确**。遗留事项对照：

| 07-26 遗留项 | 本次复核结论 |
|---|---|
| 多步编排模块（P0） | ✅ M1 已落地（task_plan + PlanExecutor），但引入新问题 P1-J（RUNNING 重跑）、C11/C12 |
| 审批事件可靠投递 outbox（P1） | ❌ 仍未处理；审批后任务自动续跑仍缺 |
| webhook 签名 / owner 身份（P1，对外前 P0） | ❌ **仍未处理，本次升格为 P0** |
| provider 共享 HTTP client（P2） | ❌ 仍未处理（本次确认全项目 12 处 `new OkHttpClient`） |
| 前端假设确认 UI / 执行入口 UI（P1） | 部分：执行入口后端已就绪，前端 UI 状态待确认 |
| pending_id 索引 / decided_by 字段（P2） | ❌ 索引仍未补（C6）；decided_by 状态待确认 |
| RAG 真实 embedding / 内容真实 MCP / Telegram 入站（P2） | ❌ 仍为占位/默认关闭 |

**结论**：上一轮修复质量高、无回归；但安全闸门类遗留项连续两轮被搁置，是当前最大的技术债。

---

## 12. 局限与待确认项

1. 微信 XML→JSON 转换发生在**仓库外 Python 网关**（`WechatGatewayClient` 调用 `/send`，入站是 JSON），其签名/XXE 处理无法在本仓库验证——P0-1 的修复需要与网关侧协同。
2. 运行时行为未做动态验证：未实际启动应用/跑压测（本次为静态评审 + 测试代码审阅；docs 记载 292 测试通过）。
3. Redis 部署网络隔离、`chat_message` 敏感字段加密需求属部署/业务决策，无法静态判定。
4. `TaskQueryController` 是否被全局安全过滤器覆盖、`ToolApprovalService` 对历史数据重放是否保证 taskId 非空、ResearchAgentWorker 每日复盘是否按日期幂等——三个点标注待确认，建议作者逐一核实。
5. 前端评审覆盖了 `frontend/src` 全部 19 个源文件（含 1760 行 `App.tsx` 全文）与构建配置，但未做浏览器端运行验证（无 Playwright/截图复核），交互缺陷（如审批流可用性）不在结论范围内。
6. 评分权重未在真实样本上校准（CLAUDE.md 自述），其误杀率（C4）是运营风险而非代码风险。

---

*本报告由 7 个并行模块评审 + 主审交叉验证合成；所有 P0/P1 声明均经主审复核关键文件原文确认。*
