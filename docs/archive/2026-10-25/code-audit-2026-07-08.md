> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 代码审计（第二轮·深度）

> 日期：2026-07-08
> 方法：派出多个子代理分维度**直接读源码**（非读文档），覆盖运行时并发、安全/审批信任根、AI 路由/MCP、数据一致性/事务/配置。每条结论附 `文件:行号`。
> 与 `code-audit-2026-07-05.md` 的关系：上一轮聚焦"过度设计收敛"，这一轮聚焦"正确性与安全硬伤"。

## 一句话结论

功能骨架是真接通的（安全三关、状态机、MCP→ToolGuard、fallback 链都不是空壳），但存在**三类系统性硬伤**：

1. **审批链的信任根可伪造**——主人身份靠客户端自报的 `fromId`，MCP 审批执行绕过 ToolGuard 且默认无鉴权。
2. **全项目零事务**——所有"改状态+记审计+改业务表"的多步写都非原子，恰恰这套系统靠三张表互证做断点恢复。
3. **全链路无锁的 check-then-act**——审批、领取、熔断计数都有 TOCTOU 竞态，导致重复发送/重复执行/丢更新。

当前形态只适合**单机隔离自用**。端口一旦对外可达，冒充主人和绕过人工审批执行外部写都是直接可达路径。

---

## 🔴 严重（上线前必须修）

### S1. 主人身份靠可伪造的 `fromId`，webhook 无签名校验
`WechatController.java:44` 直接 `@RequestBody IncomingMessage`，`fromId` 是请求体明文；`OwnerIdentityService.isOwner`（`OwnerIdentityService.java:65-71`）只做 `Objects.equals`。
任何能访问 7824 端口的人 POST `{"fromId":"<owner-id>"}` 即变成主人：触发 `OwnerDirectApproveRule` 自动 APPROVE、绕过白名单、冒充主人发 `y/n/e` 批准任意草稿。**这是整条审批链的信任根，却建立在一个可伪造字段上。**
→ 修：webhook 入口加 HMAC/签名校验；owner 判定不能只靠 fromId。

### S2. MCP 审批执行绕过 ToolGuard 二次裁决 + 默认无鉴权
`ToolApprovalService.approve()`（`ToolApprovalService.java:68-97`）批准即直接 `transport.callTool`，注释明说"不再走 ToolGuard"。唯一入口 `McpController.approve`（`McpController.java:98-109`）的守卫在 `approval-token` 为空时**直接放行**（`:148-150`），且不校验调用者是否为主人。
默认配置（token 留空）下，任何人可 `GET /api/mcp/pending` 拿挂起 ID → `POST /api/mcp/approve` 执行被判定"需人工审批"的 L3 外部写工具。**人在回路被绕过。**
→ 修：审批接口强制 owner 校验；批准执行仍应过一次风险确认。

### S3. 全项目零 `@Transactional`，多步写全部非原子
grep 全 `src/main/java`，`@Transactional` 命中数 **0**。关键证据：
- `TaskSnapshotStore.persist()`（`:309-328`）：改快照 → 记流转 → 记事件，三条独立 SQL。中途崩 → 快照已变但审计链断。CLAUDE.md 声称"每次状态变化都记录"，实际不保证。
- `TaskSnapshotStore.tryClaim()`（`:108-120`）：claim UPDATE 先提交，后补流转/事件，失败则任务已 RUNNING 但无 READY→RUNNING 记录。
- `ContentPipelineService.requestVideoApproval`（`:198-234`）：content_piece 状态与 checkpoint 分两次写。崩在中间 → 恢复逻辑依赖 checkpoint，会误判"未创建审批"从而**重复创建审批**。
- `ToolApprovalService.approve`（`:73-97`）：markDecided 与 audit 回填两次独立写。
→ 修：多步 DB 写加 `@Transactional`；Redis/外部发送步骤拆到事务外或走补偿。

### S4. 每次 MCP 工具调用前重复拉取所有 server 的 tools/list
`McpToolService.callTool` → `registry.transportForTool`（`McpToolRegistry.java:42-55`）对每个 server 实时 `listTools()`，无缓存。后果：慢 + 脆——列表拉取失败会让明明存在的工具返空 → 报 "tool not found"，把网络错误误报成工具不存在。
→ 修：缓存工具→transport 映射，带 TTL 或按需刷新。

---

## 🟡 中等

### M1. 审批链全是无锁 check-then-act（TOCTOU）
- `ToolApprovalService.approve`：`selectById` → 内存判 `PENDING` → 才 `markDecided`。两个并发 approve 都读到 PENDING → **写工具执行两次**。`reject` 同理。
- `DraftService.handleOwnerCommand`（`:180-190`）：并发或手抖两条 `y <draftId>` → **向对方发两遍**。
- 审批命令与过期补偿调度器（`DraftService.java:265`，每 5 分钟）竞态：一条置 DONE、一条置 FAILED，最终态不确定，可能草稿已发但任务标 FAILED。
→ 修：改数据库层条件更新 `UPDATE ... WHERE status='PENDING'` 或乐观锁。

### M2. 遗留手工 SQL 与 Flyway 双源，schema 已分叉
`src/main/sql/personaos.sql` 等 5 个遗留脚本与 `db/migration/` 并存。V1 建 task_snapshot 后 V6 又 ALTER 加 7 列（claimed_by/lease_expires_at 等），遗留脚本不含这些列。CLAUDE.md 的"基础设施设置"仍指向遗留脚本，与 Flyway 矛盾。误跑会得到不一致 schema。
→ 修：删除或明确标注遗留脚本作废，CLAUDE.md 指向 Flyway。

### M3. 熔断计数非原子，高并发丢更新
`AiGatewayEndpointStore.recordFailure/recordSuccess`（`:191-205`）是"读 fresh → 改 → updateById"，并发对同一 endpoint 失败会覆盖写，`failureCount` 丢更新，熔断阈值延迟触发。

### M4. OkHttpClient 每请求新建
`GeminiProvider.java:106`、`OllamaProvider.java:80`、`OpenAiCompatibleGatewayClient.java:52` 每次 `chat()` 都 `new OkHttpClient.Builder().build()`，丢失连接池复用（gateway 是高频路径）。Claude/DeepSeek 已正确做字段级复用，改法有现成参照。

### M5. 关键去重唯一约束缺失
`procedural_memory`（V1）只有普通索引无唯一约束，并发按 task_type+path 判重后插入会重复写。`chat_message`/`task_state_transition`/`task_event`/`tool_call_audit` 无幂等键，上游重投会产生重复记录。而新表（memory_profile/hypothesis_rule/ai_gateway_*）都正确建了唯一索引——**约束策略不统一**。

### M6. Gemini API Key 拼进 URL query string
`GeminiProvider.java:113-114`：`?key=<apiKey>`。当前未打印 URL，但一旦加日志拦截器/经代理就泄露。其余 provider 都用 header。

### M7. 时间字段应用层填充与 DB 默认混用
多表列 `DEFAULT CURRENT_TIMESTAMP`，但实体又用 `LocalDateTime.now()` 覆盖。`ChatMessageService.saveUserMessage`（`:63`）若上游 receivedAt 为 null 会显式写 NULL，反而覆盖不掉 DB 默认；同表 saveAiMessage（`:91`）必有值——两路径不一致。项目无 `MetaObjectHandler`。
→ 修：统一策略（全走 DB 默认 或 加 MetaObjectHandler）。

### M8. 无鉴权模式/空白名单无运行时告警
`AdminHttpGuard.java:37-39`、`McpController.java:148-150`、`SecurityFilter.java:110-114`：token/白名单为空即全放行，仅有注释，**启动时无 WARN 日志**。生产误部署无可见信号。
→ 修：启动或首次放行时打 WARN。

### M9. 首选路由未配置时静默降级 deepseek
`AiRouterService.java:56-71`：首选 provider `supports=false` 时直接进 fallback，deepseek 排第一，调用方无法从结果区分"按你要的路由"还是"降级了"，`AiChatResult` 无降级标记。

---

## 🟢 小问题

- **G1** `WechatController.java:68-71`：捕获所有异常返回 `200 "failed_but_intercepted"`，入队失败被静默吞，消息丢失且上游无感知。
- **G2** `DraftService.reportHealth`（`:437`）用 `redisTemplate.keys("draft:*")`，`KEYS` 是 O(N) 阻塞命令，应改 `SCAN`。
- **G3** draftId 6 位 / taskId 8 位 UUID 前缀，碰撞时 `y <draftId>` 可能批准错草稿。扩容前应收敛为全 UUID。
- **G4** `DeepSeekService.java:103` 打印完整用户消息明文，私人助理场景是隐私面，应与 Claude 一致只打长度。
- **G5** MCP 空 result 被判成功：`HttpJsonRpcMcpTransport.java:88-89` 当 result 为 MissingNode 时 `isError=false`、extractText 返回 ""，审计记 SUCCESS。
- **G6** `JsonMapTypeHandler` 自建 `new ObjectMapper()`，绕开 Spring 共享 bean，反序列化行为（时间格式/未知字段）可能与全局不一致；空串返回空 map，无法区分"从未写入"与"写入空 map"。
- **G7** 跨表引用无外键（pending_tool_call.audit_id、content_piece.video_pending_id 等），pending 被清理/id 复用时回写静默丢失（仅 warn）。
- **G8** `TaskSnapshotStore.updateRetryCount`（`:216-224`）绕过状态机审计改 updated_at，复盘时"时间跳变但无事件"。
- **G9** Prompt 注入检测是 ~15 词静态 denylist，只去小写+空白，全角/零宽/拼音/同义改写可绕过，`"扮演"`等子串又会误伤正常句子。作为唯一注入防线偏弱。
- **G10** `DeepSeekService.java:30-33` 缺 writeTimeout，大 body 理论上可无限阻塞（小概率）。
- **G11** `reportDraftHealthOnSchedule`（`DraftService.java:273-274`）是 private @Scheduled，能跑但非惯例，易被误改为不生效。

---

## 按主题归并的修复优先级

**第一梯队（信任根 + 数据一致性，上线前）**
S1 webhook 签名 → S2 审批 owner 强校验 → S3 多步写加事务 → M1 审批原子状态转换

**第二梯队（性能 + 正确性）**
S4 工具映射缓存 → M3 熔断原子计数 → M4 OkHttpClient 复用 → M5 唯一约束补齐

**第三梯队（可观测 + 卫生）**
M8 无鉴权告警 → M2 清理遗留 SQL → M6/G4 敏感信息 → M7 时间填充统一 → 其余 G 类

## 做得扎实的地方（公正起见）

- fallback 链真容错：单 provider 失败继续下一个，不中断（`AiRouterService.java:64-100`）。
- gateway selector 无死循环、无候选有兜底、线程安全（`GatewayEndpointSelector.java`）。
- MCP JSON-RPC 对非 2xx/error/null body 都有处理，不 NPE（`HttpJsonRpcMcpTransport.java:108-121`）。
- `McpToolService.callTool` 确实强制过 `ToolGuard`，不是空壳。
- 新表（memory/gateway/hypothesis）唯一约束和索引策略做得规范。
