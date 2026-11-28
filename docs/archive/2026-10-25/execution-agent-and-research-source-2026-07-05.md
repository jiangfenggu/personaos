> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# 执行 Agent、断点续跑、内容 Agent 与 AI 路由实施说明

日期：2026-07-05

## 本次完成内容

本文件记录 2026-07-05 起围绕执行、研究、断点续跑、内容生产和 AI 路由补齐的实现。
第一批提交补齐两块能力：

- 执行 Agent 的最小安全闭环。
- 研究 Agent 的外部只读信息源接口。

第二批实现继续补齐三块能力：

- 长任务业务断点表与 checkpoint 查询入口。
- 内容 Agent 从脚本生成扩展到视频/发布审批编排。
- AI 路由扩展到 6 家核心供应方。

对应代码提交：

```text
f95533e 类型: p1 内容: 补齐执行Agent与研究源接口
```

## 1. 执行 Agent

新增文件：

- `src/main/java/com/personaos/agent/ExecutionAgentWorker.java`
- `src/test/java/com/personaos/agent/ExecutionAgentWorkerTest.java`

接入文件：

- `src/main/java/com/personaos/runtime/TaskTypes.java`

新增任务类型：

```java
EXECUTION_TOOL_CALL
```

`ExecutionAgentWorker` 只处理 `EXECUTION_TOOL_CALL` 任务。它不直接访问文件、
网络、数据库或浏览器，也不自己实现工具执行逻辑。所有工具调用统一交给现有
`McpToolService`，继续走 `ToolGuard` 的风险裁决、审批和审计链路。

### 任务载荷格式

```json
{
  "toolName": "read_task_status",
  "arguments": {
    "taskId": "task-1"
  }
}
```

约束：

- `toolName` 必填，不能为空。
- `arguments` 可省略；省略时按 `{}` 处理。
- `arguments` 如果存在，必须是 JSON 对象。
- `arguments` 序列化后最大长度为 8000 字符。

### 状态映射

| MCP 结果 | 任务结果 |
|---|---|
| `success=true` | `DONE / COMPLETED` |
| `pendingId != null` | `SUSPENDED / AWAITING_APPROVAL` |
| `blocked=true` | `FAILED / FAILED` |
| 其他错误 | `FAILED / FAILED` |

这保证执行 Agent 第一版只补齐运行时闭环，不扩大系统权限面。写类工具、未知工具或高风险工具仍由
`McpToolService` 和 `ToolGuard` 决定是否挂起等待主人审批。

## 2. ResearchSource 接口

新增文件：

- `src/main/java/com/personaos/research/ResearchSource.java`
- `src/main/java/com/personaos/research/ResearchItem.java`
- `src/main/java/com/personaos/research/RssResearchSource.java`
- `src/main/java/com/personaos/config/ResearchProperties.java`

接入文件：

- `src/main/java/com/personaos/research/DailyReviewService.java`
- `src/main/resources/config/persona.yml`
- `src/test/java/com/personaos/research/DailyReviewServiceTest.java`

`ResearchSource` 是研究 Agent 的只读信息源接口。它允许后续把公开订阅源、内部数据库、
或已批准的 L1 只读工具接入每日复盘，但不允许写外部系统，也不允许执行需要主人审批的动作。

接口方法：

```java
String sourceName();

List<ResearchItem> collect(LocalDateTime from, LocalDateTime to);
```

`DailyReviewService` 会隔离每个来源的失败：一个来源抛异常时只记录日志并跳过，
每日复盘仍然会基于内部运行事实继续生成。

## 3. RSS/Atom 研究源

`RssResearchSource` 是 `ResearchSource` 的第一版实现。

行为边界：

- 默认关闭，不会在本地启动或定时任务中自动访问公网。
- 开启后只读取配置里的 RSS/Atom 订阅源。
- 只提取标题、链接、摘要、发布时间等轻量元数据。
- 不保存原始 HTML。
- 不调用 LLM。
- XML 解析时关闭外部实体，避免 XML 外部实体相关风险。

配置位置：

```yaml
personaos:
  research:
    cron: ${PERSONAOS_RESEARCH_CRON:0 0 7 * * *}
    external:
      enabled: ${PERSONAOS_RESEARCH_EXTERNAL_ENABLED:false}
      max-items: ${PERSONAOS_RESEARCH_EXTERNAL_MAX_ITEMS:8}
      timeout-ms: ${PERSONAOS_RESEARCH_EXTERNAL_TIMEOUT_MS:5000}
      rss-feeds: []
```

配置示例：

```yaml
personaos:
  research:
    external:
      enabled: true
      max-items: 8
      timeout-ms: 5000
      rss-feeds:
        - name: "示例资讯"
          url: "https://example.com/rss.xml"
          enabled: true
```

外部条目只会追加到 `research_report.summary` 的 `## 外部信息` 段落中，不新增数据库表，
也不改变失败任务、待审批草稿、网关失败、记忆召回等核心统计口径。

## 4. 长任务断点续跑

新增文件：

- `src/main/java/com/personaos/runtime/TaskCheckpoint.java`
- `src/main/java/com/personaos/runtime/TaskCheckpointMapper.java`
- `src/main/java/com/personaos/runtime/TaskCheckpointStore.java`
- `src/main/resources/db/migration/V13__add_task_checkpoint_table.sql`
- `src/test/java/com/personaos/runtime/TaskCheckpointStoreTest.java`

接入文件：

- `src/main/java/com/personaos/runtime/TaskQueryService.java`
- `src/main/java/com/personaos/runtime/controller/TaskQueryController.java`

`task_snapshot` 继续负责生命周期状态，例如 `READY`、`RUNNING`、`SUSPENDED`。
新增的 `task_checkpoint` 负责保存 Agent 内部业务进度，例如内容 Agent 已经完成脚本生成、
已经创建视频审批、下一步应该等待视频审批或进入发布审批。

断点字段：

| 字段 | 作用 |
|---|---|
| `task_id` | 关联运行时任务 |
| `agent_name` | 写入断点的 Agent |
| `step_key` | 业务步骤键 |
| `status` | `DONE` / `SUSPENDED` / `FAILED` |
| `payload` | 步骤结果 JSON |
| `next_step_key` | 恢复时建议执行的下一步 |

断点查询接口：

```text
GET /api/tasks/{taskId}/checkpoints
```

边界说明：

- 本轮没有伪造 LangGraph4j 断点续跑。
- 当前实现采用项目已有 PostgreSQL 事实源，把可恢复业务进度落到 `task_checkpoint`。
- 当前架构决策是不启用 LangGraph4j，`pom.xml` 中相关依赖已注释。
- 后续只有当 Agent 流程出现复杂图编排需求时，才按
  [ADR](../../adr/2026-07-05-runtime-langgraph4j-decision.md) 重新评估是否接入 LangGraph4j。

## 5. 内容 Agent 编排闭环

接入文件：

- `src/main/java/com/personaos/agent/ContentAgentWorker.java`
- `src/main/java/com/personaos/content/ContentPipelineService.java`
- `src/main/java/com/personaos/content/ContentController.java`
- `src/main/java/com/personaos/content/ContentPiece.java`
- `src/main/resources/db/migration/V14__extend_content_piece_workflow.sql`
- `src/main/resources/config/persona.yml`
- `src/main/resources/config/security.yml`

内容 Agent 现在支持两个动作：

```json
{"action": "produce", "topic": "AI 发展"}
```

```json
{"action": "publish", "contentPieceId": 1, "platform": "draft"}
```

默认动作是 `produce`。它会：

1. 用中立提示生成脚本，不调用人格配置。
2. 落库 `content_piece`，状态为 `SCRIPT_READY`。
3. 写入 `SCRIPT_GENERATED` checkpoint。
4. 通过 `McpToolService` 请求视频生成工具。
5. 如果工具需要审批，状态变为 `VIDEO_PENDING_APPROVAL`，任务挂起到
   `SUSPENDED / AWAITING_APPROVAL`。

发布动作会：

1. 读取已有 `content_piece`。
2. 通过 `McpToolService` 请求发布工具。
3. 如果工具需要审批，状态变为 `PUBLISH_PENDING_APPROVAL`，任务挂起。
4. 工具成功返回时可写入 `publish_url` 并标记 `PUBLISHED`。

新增内容字段：

| 字段 | 作用 |
|---|---|
| `video_url` | 视频工具返回的视频 URL 或资产标识 |
| `publish_url` | 发布工具返回的公开 URL 或发布记录 |
| `video_pending_id` | 视频生成工具审批记录 ID |
| `publish_pending_id` | 发布工具审批记录 ID |
| `updated_at` | 内容片段更新时间 |

安全边界：

- 视频生成和发布都按 L3 外部写处理。
- 内容 Agent 不直接调用外部发布接口。
- 所有外部动作仍走 `McpToolService -> ToolGuard -> ToolApprovalService`。
- 没有真实 MCP server 时，系统只会创建审批或记录失败，不会谎报已发布。

配置：

```yaml
personaos:
  content:
    video-tool-name: ${PERSONAOS_CONTENT_VIDEO_TOOL_NAME:content_generate_video}
    publish-tool-name: ${PERSONAOS_CONTENT_PUBLISH_TOOL_NAME:content_publish}
    default-platform: ${PERSONAOS_CONTENT_DEFAULT_PLATFORM:draft}
  tool:
    risk-overrides:
      content_generate_video: L3_EXTERNAL_WRITE
      content_publish: L3_EXTERNAL_WRITE
```

HTTP 入口：

```text
POST /api/content/produce
POST /api/content/publish
GET  /api/content/latest
GET  /api/content
```

审批结果回写：

- `ToolApprovalService` 在工具审批批准、失败或拒绝后发布 `ToolApprovalDecisionEvent`。
- `ContentToolApprovalListener` 只监听 `agentName=content` 的事件。
- 视频工具成功后回写 `video_url`，状态推进到 `VIDEO_REQUESTED`。
- 发布工具成功后回写 `publish_url`，状态推进到 `PUBLISHED`。
- 工具失败或主人拒绝时状态推进到 `FAILED`。
- 同步更新 `task_checkpoint`，避免任务恢复时重复创建审批。

本轮审计后删除了两个提前设计：

- 删除当前无调用方的 `TaskCheckpointStore.latest` 公共方法。
- 删除 `task_checkpoint.payload` 的 GIN 索引；当前没有按 payload 查询，保留该索引会增加写入成本。

## 6. 六家核心 AI 路由

新增文件：

- `src/main/java/com/personaos/ai/OpenAiProvider.java`
- `src/main/java/com/personaos/ai/GeminiProvider.java`
- `src/main/java/com/personaos/ai/GlmProvider.java`

接入文件：

- `src/main/java/com/personaos/ai/AiRouterService.java`
- `src/main/java/com/personaos/ai/AiProvider.java`
- `src/main/java/com/personaos/config/PersonaProperties.java`
- `src/main/resources/config/ai.yml`
- `.env.example`

核心供应方：

| Provider | 路由 | 说明 |
|---|---|---|
| DeepSeek | `DEEPSEEK_DEFAULT` / `DEEPSEEK_REASONING` | 默认中文与性价比路线 |
| OpenAI | `OPENAI` | 通用主力模型 |
| Claude | `CLAUDE_DIRECT` | 长文本和复杂写作 |
| GLM | `GLM` | 国内中文备选 |
| Gemini | `GEMINI` | Google 模型与多模态预留 |
| Ollama | `OLLAMA_LOCAL` | 本地隐私优先和离线兜底 |

特殊路由：

| 路由 | 说明 |
|---|---|
| `GATEWAY_POOL` | 数据库动态中转池，不计入 6 家核心供应方 |

确定性 fallback 顺序：

```text
deepseek -> openai -> claude -> glm -> gemini -> ollama -> gateway_pool
```

配置：

```yaml
personaos:
  ai:
    active: ${PERSONAOS_AI_ACTIVE:deepseek}
    openai:
      api-key: ${PERSONAOS_AI_OPENAI_API_KEY:}
      base-url: ${PERSONAOS_AI_OPENAI_BASE_URL:https://api.openai.com/v1}
      model: ${PERSONAOS_AI_OPENAI_MODEL:gpt-4o-mini}
    gemini:
      api-key: ${PERSONAOS_AI_GEMINI_API_KEY:}
      model: ${PERSONAOS_AI_GEMINI_MODEL:gemini-1.5-flash}
    glm:
      api-key: ${PERSONAOS_AI_GLM_API_KEY:}
      model: ${PERSONAOS_AI_GLM_MODEL:glm-4-flash}
```

配置为空时，对应 Provider 自动跳过，不会阻断其他模型 fallback。

## 7. 认知价值评分权重向量

接入文件：

- `src/main/java/com/personaos/config/CognitionProperties.java`
- `src/main/java/com/personaos/cognition/ValueScoringService.java`
- `src/main/resources/config/persona.yml`
- `.env.example`

阶段二价值评分原本已经具备开关、阈值、超时和 provider 配置。本轮继续把系统说明里的
"价值权重向量"补进代码，不再只让模型泛泛判断"值不值得处理"。

默认权重：

| 维度 | 默认值 | 含义 |
|---|---:|---|
| 隐私保护 `privacyProtection` | 0.95 | 隐私泄露、敏感信息暴露、越权读取会明显降低分数 |
| 主人省时 `ownerTimeSaving` | 0.85 | 能减少重复劳动、上下文切换和人工处理的请求会提高分数 |
| 社交维系 `socialMaintenance` | 0.80 | 重要联系人、关系温度、必要回复会提高分数 |
| 变现效率 `monetizationEfficiency` | 0.70 | 内容生产、研究复盘、商业机会等复利任务会提高分数 |
| 成本控制 `costControl` | 0.65 | token、API、延迟和运维成本会降低无收益请求的分数 |
| 风险规避 `riskAvoidance` | 0.90 | 金融、发布、外部写入、合规风险会显著降低分数 |

配置：

```yaml
personaos:
  cognition:
    value-scoring:
      enabled: ${PERSONAOS_COGNITION_VALUE_SCORING_ENABLED:false}
      provider: ${PERSONAOS_COGNITION_VALUE_SCORING_PROVIDER:api}
      threshold: ${PERSONAOS_COGNITION_VALUE_SCORING_THRESHOLD:0.5}
      timeout-ms: ${PERSONAOS_COGNITION_VALUE_SCORING_TIMEOUT_MS:2000}
      weights:
        privacy-protection: ${PERSONAOS_COGNITION_WEIGHT_PRIVACY_PROTECTION:0.95}
        owner-time-saving: ${PERSONAOS_COGNITION_WEIGHT_OWNER_TIME_SAVING:0.85}
        social-maintenance: ${PERSONAOS_COGNITION_WEIGHT_SOCIAL_MAINTENANCE:0.80}
        monetization-efficiency: ${PERSONAOS_COGNITION_WEIGHT_MONETIZATION_EFFICIENCY:0.70}
        cost-control: ${PERSONAOS_COGNITION_WEIGHT_COST_CONTROL:0.65}
        risk-avoidance: ${PERSONAOS_COGNITION_WEIGHT_RISK_AVOIDANCE:0.90}
```

边界说明：

- 默认仍关闭，不会给每条消息增加模型调用成本。
- 启用后只影响"是否值得继续处理"的评分，不调用人格配置。
- 价值评分不能跳过安全审批；金融、发布、外部写入仍走安全层和工具审批链路。
- LLM 超时、不可用或输出无法解析时继续 fail-open 放行，避免正常消息被评分服务故障误伤。

## 8. Telegram 与飞书真实出站通道

接入文件：

- `src/main/java/com/personaos/telegram/TelegramMessageChannel.java`
- `src/main/java/com/personaos/feishu/FeishuMessageChannel.java`
- `src/main/java/com/personaos/config/PersonaProperties.java`
- `src/main/resources/config/persona.yml`
- `.env.example`

Telegram 通道现在会在开启并配置 `bot-token` 后调用 Telegram Bot API：

```text
POST /bot{token}/sendMessage
```

飞书通道现在会先获取并缓存 `tenant_access_token`，再调用消息发送接口：

```text
POST /open-apis/auth/v3/tenant_access_token/internal
POST /open-apis/im/v1/messages?receive_id_type=...
```

边界说明：

- 两个通道默认关闭。
- token、app id、app secret 全部通过环境变量注入，不写入仓库。
- 本轮只补通道实现和本地协议测试，不在未配置真实账号时自动发送消息。

## 9. MCP HTTP JSON-RPC 协议测试

新增测试：

- `src/test/java/com/personaos/mcp/HttpJsonRpcMcpTransportTest.java`

覆盖内容：

- `tools/list` 请求能解析工具列表。
- `tools/call` 请求能解析工具调用结果。
- JSON-RPC error 能映射为 `McpToolResult.error`。

边界说明：

- 当前测试用本地 `HttpServer` 模拟 MCP HTTP JSON-RPC 协议。
- 真实 MCP server 的端到端联调仍需要后续提供 server 地址、认证方式和实际工具清单。

## 10. 验证结果

已执行相关测试：

```powershell
mvn test "-Dtest=ExecutionAgentWorkerTest,DailyReviewServiceTest"
```

结果：

```text
Tests run: 9, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

本次实现过程中也执行过全量后端测试和前端构建：

```powershell
mvn test
npm run build
```

结果分别通过：

```text
Tests run: 202, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

```text
vite build completed successfully
```

第二批实现后执行：

```powershell
mvn test
```

结果：

```text
Tests run: 214, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

重点覆盖：

- `AiRouterServiceTest`
- `ContentAgentWorkerTest`
- `ContentPipelineServiceTest`
- `TaskCheckpointStoreTest`
- `TaskQueryControllerTest`
- `TaskQueryServiceTest`

第三批补充通道、MCP 协议测试和价值权重后执行：

```powershell
mvn test "-Dtest=TelegramMessageChannelTest,FeishuMessageChannelTest,HttpJsonRpcMcpTransportTest"
mvn test "-Dtest=ValueScoringServiceTest"
```

结果：

```text
Tests run: 7, Failures: 0, Errors: 0, Skipped: 0
Tests run: 6, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

第三批合并后的全量后端测试：

```powershell
mvn test
```

结果：

```text
Tests run: 222, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

审批回写和代码审计后执行：

```powershell
mvn test "-Dtest=ContentToolApprovalListenerTest,ContentPipelineServiceTest,ToolApprovalServiceTest"
```

结果：

```text
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

审计收敛后的全量后端测试：

```powershell
mvn test
```

结果：

```text
Tests run: 228, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

审计记录见：

```text
docs/code-audit-2026-07-05.md
```

## 11. 后续接入建议

1. 执行 Agent 后续只扩展任务创建入口，不在 Agent 内新增工具执行逻辑。
2. 任何写类工具继续通过 `McpToolService` 和 `ToolGuard` 进入审批链路。
3. 新增研究来源时实现 `ResearchSource`，并保持只读、可失败、可跳过。
4. 外部研究源开启前先配置明确的订阅源列表，不使用默认公网依赖。
5. 接真实视频 MCP server 后，先联调 `content_generate_video`，再联调 `content_publish`。
6. OpenAI、Gemini、GLM 的 API Key 必须通过环境变量注入，不写入仓库。
7. 价值评分默认关闭；准备启用前先用真实消息样本调权重和阈值，避免过度拒绝正常请求。
