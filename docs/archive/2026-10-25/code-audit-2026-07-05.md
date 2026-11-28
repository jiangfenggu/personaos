> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 代码审计记录

日期：2026-07-05

## 审计范围

本次审计覆盖当前未提交改动中的新增能力：

- 长任务业务断点：`task_checkpoint`、`TaskCheckpointStore`、任务查询接口。
- 内容 Agent：脚本生成、视频审批、发布审批、审批结果回写。
- AI 路由：DeepSeek、OpenAI、Claude、GLM、Gemini、Ollama、gateway pool。
- 认知价值评分：价值权重向量。
- 出站通道：Telegram、飞书。
- MCP HTTP JSON-RPC 协议测试。

审计目标不是继续堆功能，而是确认：

- 有没有绕过安全层的外部写操作。
- 有没有为了“看起来完整”而加的无用抽象。
- 有没有误导性注释或文档。
- 有没有状态机断点无法恢复的真实缺口。

## 发现并修复的问题

### 1. 内容工具审批后没有业务状态回写

问题：

`ToolApprovalService.approve()` 会执行 MCP 工具并更新 `pending_tool_call`，
但内容片段仍停在：

- `VIDEO_PENDING_APPROVAL`
- `PUBLISH_PENDING_APPROVAL`

这会导致内容 Agent 看起来已经挂起审批，但主人批准后业务表没有推进。

修复：

- 新增 `ToolApprovalDecisionEvent`。
- `ToolApprovalService` 在批准执行、执行失败、拒绝时发布审批结果事件。
- 新增 `ContentToolApprovalListener` 监听 `agentName=content` 的事件。
- 事件发布有异常保护：业务监听器回写失败只记录日志，不反向破坏审批接口返回。
- 视频审批成功后回写：
  - `content_piece.video_url`
  - `content_piece.status=VIDEO_REQUESTED`
  - `task_checkpoint.status=DONE`
- 发布审批成功后回写：
  - `content_piece.publish_url`
  - `content_piece.status=PUBLISHED`
  - `task_checkpoint.status=DONE`
- 审批拒绝或工具失败时回写：
  - `content_piece.status=FAILED`
  - `task_checkpoint.status=FAILED`

安全边界：

事件只在审批后发布，不会让内容模块直接执行工具。
外部写操作仍然是：

```text
ContentAgent -> McpToolService -> ToolGuard -> ToolApprovalService -> McpTransport
```

### 2. 内容断点恢复会把 DONE/FAILED 误判为 SUSPENDED

问题：

原逻辑只判断 `VIDEO_APPROVAL_REQUESTED` 或 `PUBLISH_APPROVAL_REQUESTED`
断点是否存在。审批结果回写后，同一个断点会从 `SUSPENDED` 变为 `DONE`
或 `FAILED`，如果仍按“存在即挂起”处理，会重复返回等待审批。

修复：

`ContentPipelineService` 现在按断点状态恢复：

| checkpoint 状态 | 恢复行为 |
|---|---|
| `SUSPENDED` | 返回挂起，等待主人审批 |
| `DONE` | 返回完成，不重复创建审批 |
| `FAILED` | 返回失败，不重复调用工具 |
| 无断点 | 继续创建下一步审批 |

### 3. `V14` 迁移注释误导

问题：

`V14__extend_content_piece_workflow.sql` 原注释写了“V11 已同步加入这些列”，
但当前 `V11` 实际保持原始脚本字段，没有回改历史迁移。

修复：

注释已改为：

- 不回改 V11，避免 Flyway checksum 不一致。
- V14 专门负责补齐视频审批、发布审批、外部结果链接和更新时间字段。

### 4. 删除一个当前无调用方的公共方法

问题：

`TaskCheckpointStore.latest(String taskId)` 当前没有调用方。它不是错误，
但在当前阶段属于提前暴露的公共 API。

处理：

已删除该方法。当前只保留真实使用的：

- `save`
- `find`
- `listByTask`

### 5. 删除 `payload` 的 GIN 索引

问题：

`task_checkpoint.payload` 当前只作为结构化恢复载荷写入和读取，
没有任何按 JSONB payload 条件查询的代码。提前加 GIN 索引会增加写入成本，
也会误导后续以为系统已经需要 payload 查询。

处理：

已从 `V13__add_task_checkpoint_table.sql` 删除：

```sql
CREATE INDEX IF NOT EXISTS idx_task_checkpoint_payload_gin ON task_checkpoint USING GIN (payload);
```

保留索引：

- `task_id`
- `agent_name`
- `status`
- `updated_at`

## 保留但需要说明的设计

### 1. `ToolApprovalDecisionEvent` 不是过度设计

看起来新增了一个事件类，但它解决的是明确的边界问题：

- MCP 层不应该依赖内容模块。
- 内容模块必须在审批结束后回写自己的业务状态。
- 未来执行 Agent 或其它工具也可能需要监听审批结果。

如果把内容回写直接写进 `ToolApprovalService`，MCP 审批服务会逐渐变成业务大杂烩。
因此保留事件是合理的。

### 2. 价值评分 6 个权重暂时保留

当前权重：

- 隐私保护
- 主人省时
- 社交维系
- 变现效率
- 成本控制
- 风险规避

其中“风险规避”确实和安全层有概念重叠，但它只影响价值评分，
不能替代安全审批。评分默认关闭，不会增加默认成本。

保留理由：

- 系统说明中已经明确有价值权重向量。
- “等”表示不只三项，主人省时、成本控制、风险规避是 Agent 系统常见决策维度。
- 当前通过配置暴露，后续可以按真实样本调权重，不需要改代码。

### 3. Telegram / 飞书真实通道暂时保留

这两块不是当前内容 Agent 的核心，但它们服务于“审批通知推给主人”这个主链路。

保留理由：

- 默认关闭。
- 需要 token / app id / app secret 才会发送。
- 测试使用本地 `HttpServer`，不依赖公网。
- 统一走 `MessageDeliveryService`，没有散落到业务模块里。

### 4. 六家 AI Provider 保留

OpenAI、GLM 复用 `OpenAiCompatibleGatewayClient`，没有重复写 HTTP 逻辑。
Gemini 协议不是 OpenAI-compatible，因此单独 Provider 是必要的。

当前没有把所有 provider 做成反射或动态插件，避免过度抽象。

## 仍未伪装完成的事项

这些不是代码 bug，而是需要真实外部环境的接入项：

- 真实 MCP server 端到端联调。
- `content_generate_video` 和 `content_publish` 的实际工具协议确认。
- pgvector RAG 需要 PostgreSQL 安装扩展并手动执行可选 DDL。
- RAG 默认 placeholder embedding 不是语义检索。
- 前端控制台还没有展示内容 checkpoint 和审批回写状态。

## 注释规范审计

新增和修改的 Java 类型已经补中文 Javadoc 或中文说明：

- `ToolApprovalDecisionEvent`
- `ContentToolApprovalListener`
- `ContentPipelineService` 的断点恢复注释
- `CognitionProperties`
- `ValueScoringService`
- AI Provider 类
- Telegram / 飞书通道类
- Task checkpoint 类与 store

注释原则：

- 说明边界和原因，不写“把 A 赋值给 B”这类低价值注释。
- 对安全边界、断点恢复、审批回写写详细注释。
- 对简单 getter/setter、Lombok 字段不额外堆注释。

## 验证

已执行聚焦测试：

```powershell
mvn test "-Dtest=ContentToolApprovalListenerTest,ContentPipelineServiceTest,ToolApprovalServiceTest"
```

结果：

```text
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

后续还需要在所有收敛修改完成后再跑一次：

```powershell
mvn test
```

全量测试已执行：

```text
Tests run: 228, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

编译阶段仍提示 `ConversationContextManager` 存在 unchecked/unsafe 操作。
该提示来自既有微信上下文代码，不是本轮新增内容 Agent、审批回写或测试代码引入。
