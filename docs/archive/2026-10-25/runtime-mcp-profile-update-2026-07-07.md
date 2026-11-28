> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# 运行时心跳、本地 MCP 与画像设计更新

> 日期：2026-07-07
> 目标：补齐当前最影响本机可用性的三处代码缺口，并明确主人画像与对方画像的后续设计边界。

## 1. 本轮代码改动

### 1.1 默认白名单改为本地放行

`src/main/resources/config/security.yml` 中的默认白名单已改为空列表。

原因：

- `系统说明.txt` 明确写了“白名单为空时进入开发模式，放行所有消息”。
- 仓库里不应该写死 `test_user_001` 或“好友微信ID_2”这类示例 ID。
- 这个项目当前是本机自用，不需要登录鉴权，也不应该因为默认白名单挡住真实微信消息。

当前行为：

- 白名单为空：非群聊消息继续通过 prompt 注入检测和内容安全检查，然后放行。
- 白名单不为空：非主人消息必须命中白名单。
- 主人身份仍可绕过白名单，但不能绕过 prompt 注入检测。
- 群聊消息仍按当前安全策略拦截，避免群友通过群消息控制系统。

对应测试：

- `SecurityFilterTest.emptyWhitelistAllowsLocalNonOwnerMessage`

### 1.2 长任务租约心跳

本轮补齐了 `task_snapshot` 的租约续期能力。

新增/修改点：

- `TaskStateMapper.renewLease(...)`
- `TaskSnapshotStore.renewLease(...)`
- `RuntimeProperties.Worker.heartbeatIntervalMs`
- `TaskWorker.runClaimed(task, leaseOwner)`
- `TaskDispatcher` 调用 `runClaimed(..., "dispatcher")`

设计原则：

- 租约属于运行时，不属于具体 Agent。
- `AgentWorker` 不需要自己知道心跳细节。
- Redis 快路领取者是 `worker`，PostgreSQL 恢复路领取者是 `dispatcher`。
- 心跳续租必须校验 `claimed_by`，避免旧执行线程覆盖新领取者。
- 心跳只刷新 `lease_expires_at` 和 `last_heartbeat_at`，不写状态流转日志，因为任务生命周期没有变化。

为什么必须做：

如果一个内容任务、研究任务或执行任务运行超过 `leaseSeconds`，但没有心跳，Dispatcher 会误以为执行者已死，把 RUNNING 任务回收成 READY，导致同一个任务被重复执行。心跳补上后，正常运行中的长任务会持续延长租约，只有进程崩溃或线程卡死导致心跳停止，任务才会被回收。

对应测试：

- `TaskSnapshotStoreTest.renewLeaseUpdatesHeartbeatWithoutTransitionLog`
- `TaskSnapshotStoreTest.renewLeaseReturnsFalseWhenTaskIsNoLongerOwnedByWorker`
- `TaskWorkerTest.runClaimedUsesLeaseOwnerWhenSendingHeartbeat`

### 1.3 最小本地 MCP Server

新增 `LocalContentMcpServerController`，路径：

```text
POST /api/dev/local-mcp
```

默认关闭：

```yaml
personaos:
  dev:
    local-mcp:
      enabled: false
```

用于验证两个内容工具：

- `content_generate_video`
- `content_publish`

它只返回本地占位地址，不调用真实视频平台，不发布到外部账号：

```text
local-video://content/{contentPieceId}
local-publish://{platform}/content/{contentPieceId}
```

本地验证配置示例：

```env
PERSONAOS_MCP_ENABLED=true
PERSONAOS_MCP_PRIMARY_NAME=content
PERSONAOS_MCP_PRIMARY_BASE_URL=http://127.0.0.1:7824/api/dev/local-mcp
PERSONAOS_MCP_PRIMARY_ENABLED=true
PERSONAOS_DEV_LOCAL_MCP_ENABLED=true
```

注意：

- 这不是未来真实视频/发布 MCP 的替代品。
- 它的作用是证明 PersonaOS 的 MCP 客户端、工具发现、工具调用、工具审批和内容 Agent 参数链路可以跑通。
- `content_generate_video`、`content_publish` 当前仍按工具风险配置走审批，不会首次自动执行。

对应测试：

- `LocalContentMcpServerControllerTest.toolsListReturnsContentVideoAndPublishTools`
- `LocalContentMcpServerControllerTest.generateVideoReturnsLocalVideoUrl`
- `LocalContentMcpServerControllerTest.publishReturnsLocalPublishUrl`
- `LocalContentMcpServerControllerTest.missingContentPieceIdReturnsToolErrorResult`

## 2. 画像应该怎么做

### 2.1 结论

画像不要另起一套新系统。当前代码里已经有可用基础：

- `MemoryItem`：原子事实。
- `MemoryEvidence`：事实证据。
- `MemoryProfile`：派生画像。
- `ExternalIdentity`：跨平台身份映射。
- `MemorySubjectResolver`：把消息解析到 OWNER、CONTACT、GROUP 主体。
- `MemoryProfileProjector`：把事实投影成画像。
- `ContactProfileAnalyzer`：对联系人做轻量结构化归纳。

下一步应该沿用这条线：画像是事实的投影，不是事实本身。

### 2.2 主人画像

主人画像的主体：

```text
subject_type = OWNER
subject_id = {channel}:{owner_external_id}
```

主人画像应该记录：

- 稳定偏好：喜欢短回复、喜欢先结论、讨厌废话。
- 价值权重：隐私保护、节省时间、社交维系、变现效率、风险规避。
- 长期目标：做 PersonaOS、内容变现、研究主题。
- 工作习惯：常用通道、常用审批方式、每日复盘偏好。
- 明确边界：哪些事情永远要审批，哪些事情只能提醒不能执行。
- 风格样本：只给社交 Agent 使用，不给安全、运行时、研究、执行 Agent 使用。

主人画像不能做的事：

- 不能覆盖安全规则。
- 不能让金融、发布、删除、账号操作绕过审批。
- 不能把“人格”扩散到内容 Agent、研究 Agent、执行 Agent。

一句话：主人画像服务于个性化和效率，不服务于越权。

### 2.3 对方画像

对方画像的主体：

```text
subject_type = CONTACT
subject_id = stable subject id
```

对方画像应该记录：

- 身份信息：昵称、平台 ID、跨平台映射、关系类型。
- 沟通偏好：喜欢简短、喜欢正式、能接受玩笑、是否需要先解释原因。
- 兴趣主题：AI、编程、创业、游戏、健身等。
- 关系状态：最近互动、关系温度、是否长期未联系。
- 敏感边界：不喜欢的话题、容易误解的表达、金钱/承诺/隐私边界。
- 回复建议：这次和这个人说话时应该怎么把握语气。

对方画像不能做的事：

- 不能把低置信度推断当成事实。
- 不能输出心理诊断。
- 不能用 MBTI、依恋风格等标签做强决策。
- 不能绕过主人确认直接推进关系或发送高风险消息。

一句话：对方画像只给社交回复提供上下文，不参与系统底层安全决策。

### 2.4 事实、推断、画像三层必须分开

建议保持三层：

| 层级 | 数据 | 作用 |
|---|---|---|
| 事实层 | `memory_item` + `memory_evidence` | 可追溯、可审核、可删除。 |
| 推断层 | 低置信度标签、沟通风格、兴趣归纳 | 辅助回复，但必须标注来源和置信度。 |
| 画像层 | `memory_profile.profile_json` | 为 prompt 快速读取的派生摘要。 |

不要把画像当成真相。画像可以随时重建，事实和证据才是长期记忆的根。

### 2.5 建议的 profile_json 结构

主人画像：

```json
{
  "subjectType": "OWNER",
  "subjectId": "WECHAT:owner-id",
  "preferences": {
    "replyLength": "short",
    "answerOrder": "conclusion_first"
  },
  "values": {
    "privacyProtection": 0.95,
    "riskAvoidance": 0.90,
    "socialMaintenance": 0.80
  },
  "boundaries": [
    "金融操作必须审批",
    "发布操作必须审批",
    "人格只用于社交回复"
  ],
  "goals": [
    "完成 PersonaOS 本机可用版本",
    "内容 Agent 后续接真实视频和发布 MCP"
  ],
  "lastObservedAt": "2026-07-07T00:00:00"
}
```

对方画像：

```json
{
  "subjectType": "CONTACT",
  "subjectId": "WECHAT:friend-id",
  "displayName": "某联系人",
  "relationship": "朋友/熟人",
  "interests": ["AI", "编程"],
  "communicationStyle": {
    "traits": ["偏好短回复", "偏好先说结论"],
    "summary": "偏好短回复，偏好先说结论"
  },
  "sensitiveTopics": [],
  "replyAdvice": [
    "回复控制在一到两句",
    "先给结论，再补必要原因"
  ],
  "inferences": [
    {
      "label": "可能偏目标导向",
      "confidence": 0.55,
      "source": "heuristic"
    }
  ],
  "lastObservedAt": "2026-07-07T00:00:00"
}
```

### 2.6 后续实现计划

优先级 P0：

1. 让主人消息也进入 `OWNER` 主体画像投影，而不是只做联系人画像。
2. 给 `MemoryProfileProjector` 增加 OWNER 分支，输出主人偏好、边界、目标。
3. 在 `MemoryProfile.sourceMemoryIds` 中继续保留来源事实 ID，保证画像可追溯。

优先级 P1：

1. 给对方画像增加关系温度字段，但只作为提醒，不自动发消息。
2. 增加画像审计接口：查看某个画像由哪些事实生成。
3. 增加画像手动修正能力：主人可以把某条推断标成错误。

优先级 P2：

1. 如果 JSON 画像越来越复杂，再考虑拆出专门的 `profile_inference` 表。
2. 接入更专业的人格/沟通风格分析前，必须保留“低置信度、仅建议”的边界。
3. 画像可以进入 RAG 或向量召回，但不能替代事实证据。

## 3. 暂时不做的事

本轮明确不做：

- 不增加登录、鉴权或 token 输入。
- 不启动系统。
- 不接真实外部视频/发布平台。
- 不新增画像表。
- 不把 MCP 本地验证服务默认打开。
- 不让画像影响安全审批。

## 4. 下次继续时先看什么

如果下一步继续补画像代码，建议先读：

1. `MemorySubjectResolver`
2. `MemoryProfileProjector`
3. `ContactProfileAnalyzer`
4. `MemoryItem` / `MemoryEvidence`
5. `OwnerIdentityService`
6. `SocialReplyPipeline`

如果下一步验证内容 MCP，建议先看：

1. `LocalContentMcpServerController`
2. `HttpJsonRpcMcpTransport`
3. `McpToolService`
4. `ToolApprovalService`
5. `ContentPipelineService`
