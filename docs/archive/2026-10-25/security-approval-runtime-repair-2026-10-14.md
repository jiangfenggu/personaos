> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# 安全入口、审批恢复与运行时修复

日期：2026-10-14。本文记录本轮实际改动，不替代历史设计与尚未完成的路线图。

## 1. 修复范围

| 原问题 | 当前行为 | 主要代码 |
|---|---|---|
| 微信请求体身份可伪造 | 解析消息前验证独立网关令牌；审批服务再次核对渠道主人 | `WechatIngressFilter`、`DraftService` |
| 管理令牌缺失时匿名放行 | 缺失返回 503，错误返回 403；prod 缺凭据拒绝启动 | `AdminHttpGuard`、`ProductionSecurityConfiguration` |
| 草稿并发审批可重复发送 | PostgreSQL 条件更新抢占 PENDING，只有胜者外发 | `DraftMessageMapper.claimPending` |
| 发送失败后任务进入不可恢复 FAILED | 发送期间原任务保持 SUSPENDED；明确拒绝重新等待审批，未知结果需要人工核对 | `DraftService.sendDraftMessage` |
| 失效执行线程覆盖新任务状态 | 每次领取使用唯一 owner，提交结果与重试检查 owner、RUNNING 和有效租约 | `TaskWorker`、`TaskSnapshotStore.finishClaim` |
| 内容审批后任务不自动继续 | 结果、断点与恢复状态事务化回写；视频完成后进入独立发布审批 | `ContentToolApprovalListener`、`ContentPipelineService` |
| 进程内审批事件丢失 | 每分钟查询数据库中未消费的终态，重放业务结果，不重执行工具 | `ContentApprovalReconcileJob` |

## 2. 配置和接口兼容变化

新增或改变的设置：

| 环境变量 | 默认值 | 含义 |
|---|---|---|
| `PERSONAOS_SERVER_ADDRESS` | `127.0.0.1` | 后端默认只监听回环地址 |
| `PERSONAOS_ADMIN_TOKEN` | 空 | 管理接口必需；为空拒绝访问，不再自动放行 |
| `PERSONAOS_WECHAT_INBOUND_TOKEN` | 空 | 微信入站网关共享令牌，与管理令牌分开配置 |
| `PERSONAOS_WECHAT_GATEWAY_IDEMPOTENT` | `false` | 外部网关已实现 requestId 幂等时才设为 true |

微信网关调用 `/api/wechat/message` 必须携带：

```text
X-PersonaOS-Gateway-Token: <与 PERSONAOS_WECHAT_INBOUND_TOKEN 相同的值>
```

缺少服务端配置返回 503，错误或缺少请求令牌返回 403。健康检查
`GET /api/wechat/health` 不需要令牌。通过网关认证后，原有 `@SecureCheck` 内容安全检查继续执行。

管理接口仍使用 `X-PersonaOS-Admin-Token`，MCP 高风险工具仍使用原有的独立审批机制。
使用 `SPRING_PROFILES_ACTIVE=prod` 时，管理令牌或微信网关令牌缺失会阻止启动。
需要远程访问时显式配置监听地址，并通过 HTTPS 反向代理传输凭据。

这是共享令牌认证，不是消息签名或防重放协议。持有令牌的网关必须准确填充发送者身份；
网关之外的客户端不应获得令牌。事件 ID 去重、HMAC 签名和限流仍是可进一步增强的部分。

`.env.example` 只提供配置示例。普通 `mvn spring-boot:run` 不会自动读取 `.env`；
启动前需将相应变量放入进程环境，或使用 IDE 的环境变量配置。

## 3. 草稿审批与发送恢复

### 3.1 数据和并发约束

- 草稿先写入 PostgreSQL，再尝试写 Redis 缓存；缓存失效不改变审批结果。
- 审批时从数据库读取最新草稿，不信任缓存中的 PENDING。
- 批准/编辑通过 `WHERE status='PENDING' AND expires_at > now` 抢占为 SENDING。
- 编辑内容在抢占时保存，进程中断后仍能核对实际尝试发送的文本。
- 拒绝和过期也使用条件更新，不能覆盖已经抢占的发送。
- 新草稿 ID 为 32 位 UUID 十六进制字符串；已有短 ID 仍可处理。

### 3.2 发送结果

| 结果 | 草稿状态 | 后续操作 |
|---|---|---|
| 明确成功 | SENT / EDITED_AND_SENT | 原任务 SUSPENDED → RESUMED → DONE |
| 明确 HTTP 4xx 拒绝，408 除外 | PENDING | 处理网关问题后重新批准，原任务仍等待审批 |
| 网络异常、408、5xx 或无法确认的结果 | SEND_UNCERTAIN | 禁止自动重发，需要主人核对 |
| 抢占发送后进程中断 | SENDING | 十分钟后由定时对账标为 SEND_UNCERTAIN |

`y <id>` 批准、`n <id>` 拒绝、`e <id> <文本>` 编辑并批准仍然可用。
新增命令只适用于 SEND_UNCERTAIN：

- `r <id>`：主人已在外部渠道确认**没有发送**，重新开放审批并刷新有效期。此命令不发送消息；再用 y/e 明确批准。
- `s <id>`：主人已在外部渠道确认**已经发送**，补记成功并结束任务，不再次发送。

十分钟只是识别可能中断发送的等待时间，不能证明外部操作失败。执行 r 之前必须核对渠道记录，
不能以“没收到 HTTP 响应”为依据。系统不宣称外部投递的 exactly-once 保证。

微信客户端默认关闭应用层和 OkHttp 连接失败自动重试。只有确认网关按 requestId 去重后，
才能启用 `PERSONAOS_WECHAT_GATEWAY_IDEMPOTENT=true`；这时原 max-retries 设置才生效。

每五分钟对账已提交终态但原任务仍未同步的草稿，并检查过期草稿。原任务尚在 RUNNING 时不强行
覆盖，等待 Worker 写入 SUSPENDED 后补偿。通知主人失败保留 PENDING，不再使草稿失去审批入口。

## 4. 租约与结果提交

Worker 和 Dispatcher 分别使用 `worker:<UUID>`、`dispatcher:<UUID>` 作为每次领取标识，
避免同类执行线程共用固定字符串导致旧租约与新租约混淆。

执行前先验证续租；心跳失败标记失去租约。最终提交仍通过数据库条件更新检查：

```text
task_id 匹配
AND status = RUNNING
AND claimed_by = 本次领取标识
AND lease_expires_at >= 当前时间
```

检查失败时不提交任务终态、不推进重试次数、不推送 Redis 重试信号；已有 run 记录为 LEASE_LOST。
成功重试先把 READY 和 retry_count 写入 PostgreSQL，再推送 Redis；Redis 失败由 Dispatcher 兜底。
run 记录创建失败也进入这套受租约保护的失败记账。

这一保护约束任务快照的提交权，不能撤回已经发出的外部请求，也不意味着所有业务表写入都具备
租约隔离。外部写仍需各自的审批抢占和幂等协议。新代码不得调用不带唯一领取标识的 runClaimed 重载。

## 5. 内容审批自动续跑

生产流程现在是：

```text
脚本生成 → 视频审批 → 原任务恢复 → 发布审批 → 原任务恢复 → DONE
```

自动继续意味着创建下一审批请求，**不会跳过发布审批直接发布**。视频/发布拒绝或失败后恢复原任务，
由流水线读取 FAILED 断点结束任务，不会继续下一个外部动作。

监听器在事务中锁定对应内容行，更新内容结果、checkpoint 和任务恢复状态。
`resumeForDispatch` 原子完成 SUSPENDED → RESUMED → READY，清除旧租约，由 Dispatcher 执行。
重复视频事件不会覆盖已经进入发布阶段的内容状态；有其它 SUSPENDED 断点时不提前唤醒。

数据库对账覆盖以下窗口：

1. pending_tool_call 已终态，但进程内事件未送达。
2. 主人审批很快，事件到达时业务 checkpoint 还没写入。
3. 业务结果已消费，但 Worker 此时还未把原任务写成 SUSPENDED。

`personaos.content.reconcile-interval-ms` 默认 60000。每轮最多处理 100 条需要对账的记录；
单条失败不会阻止后续记录。对账不会重复执行已审批的外部工具。

本轮继续使用现有内容流水线，没有把内容 lane 迁入 PlanExecutor；通用 TOOL_CALL/
APPROVAL_GATE StepRunner、经验驱动计划和动态 DAG 仍未实现。

## 6. 数据库升级

新增 `V18__add_approval_recovery_indexes.sql`，由 Flyway 正常启动迁移执行：

- 内容视频、发布 pending ID 索引。
- 内容终态审批对账的部分索引。
- SENDING 草稿的 approved_at 部分索引。

新草稿状态使用现有 VARCHAR 字段，不修改已应用迁移。pgvector 仍是单独启用的可选能力。

## 7. 验证与剩余边界

验证命令：`mvn test`、`mvn package`。回归覆盖网关认证、路径编码、主人身份、审批抢占失败、未知发送核对、失效租约提交、
重复/提前审批事件、对账异常隔离和内容进入发布审批。

本轮最终 `mvn package` 成功：327 项测试，323 项通过，0 失败、0 错误、4 项跳过；
跳过项均为 Docker 不可用导致的 PostgreSQL 集成测试。打包产物为
`target/personaos-0.0.1-SNAPSHOT.jar`。文档相对链接与 `git diff --check` 检查通过。

PostgreSQL 集成测试增加真实并发草稿抢占、旧租约结果拒绝、审批对账 SQL 验证。
本机 Docker 不可用时这些测试自动跳过，不能将单元测试通过等同于真实数据库验证。

本轮未调用真实微信外发、真实视频或发布服务。外部网关必须配合新增认证头；实际发送幂等性、
渠道返回码语义以及真实 MCP 服务仍需在目标环境验收。前端入口扩展不在本次代码修复范围内。
