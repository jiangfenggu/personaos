> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 本机能力补全记录

日期：2026-07-07

## 本次边界

本次补的是“项目在你自己电脑上运行时必须真实可用”的能力，不补登录、
多用户鉴权、前端 token 输入这些后续才需要的管理能力。

当前约定：

- `personaos.admin.token` 留空时，后台 HTTP 管理接口直接放行。
- `personaos.mcp.approval-token` 留空时，MCP HTTP 接口直接放行。
- 控制台前端不要求输入 Admin Token 或 MCP Token。
- 工具安全边界仍然存在：MCP 工具调用仍走 `ToolGuard`，危险/写操作仍进入主人审批。

## 1. 真实 MCP Server 接入

### 已完成

MCP 已从纯本地注册表扩展为可连接真实 JSON-RPC over HTTP server：

- `McpProperties.servers[]`：配置 server 名称、base-url、enabled。
- `McpTransportProvider`：按配置创建 `HttpJsonRpcMcpTransport`。
- `HttpJsonRpcMcpTransport`：调用 `tools/list` 和 `tools/call`。
- `McpController.status()`：提供 `/api/mcp/status`，用于控制台查看 server 数量和工具数量。

当前配置示例：

```yaml
personaos:
  mcp:
    enabled: true
    approval-token:
    servers:
      - name: content
        base-url: http://127.0.0.1:9000/mcp
        enabled: true
```

### 为什么不加 server token

你的当前目标是本机自用，不是开放给别人访问。因此本次删除了 MCP server 级
`api-key`、`authorization-header`、`authorization-scheme` 配置，避免前端和配置文件变复杂。

以后如果要接远端共享 MCP server，再单独写 ADR 加认证，不把它混进当前本机版本。

## 2. RAG 真实 Embedding

### 已完成

RAG embedding provider 现在支持：

- `placeholder`：默认占位 provider，不消耗外部 API。
- `ollama`：本地 embedding。
- `openai`：OpenAI-compatible `/embeddings` 接口。

新增类：

- `OpenAiEmbeddingProvider`

关键配置：

```yaml
personaos:
  rag:
    enabled: true
    embedding:
      provider: openai
      dimension: 768
      openai-base-url: https://api.openai.com/v1
      openai-api-key: ${PERSONAOS_RAG_EMBEDDING_OPENAI_API_KEY:${PERSONAOS_AI_OPENAI_API_KEY:}}
      openai-model: text-embedding-3-small
      openai-timeout-ms: 30000
```

### 重要约束

`dimension` 默认是 `768`，为了匹配 `rag_pgvector.sql` 里的 `vector(768)`。
如果以后换成别的 embedding 模型，需要同步修改数据库向量维度。

## 3. 前端错误透传

### 已完成

以前控制台很多接口失败会被吞掉，用户只能看到空列表。现在：

- `frontend/src/lib/api.ts` 会把非 2xx 响应转换成 `ApiProblem`。
- `ApiErrorStrip` 会在主面板顶部显示接口错误。
- MCP、RAG、AI 中转池页面会显示后端返回的明确错误。
- 前端不再要求你输入 Admin Token / MCP Token。

### 保留的输入

AI 中转池的 `API Key` 输入仍然保留。它不是登录鉴权，而是你录入上游模型中转站时必须提交给后端加密保存的密钥。

## 4. 运行时恢复集成测试

### 已完成

新增：

- `RuntimeRecoveryPostgresIntegrationTest`

这个测试使用 Testcontainers 启动真实 PostgreSQL，验证三件事：

1. 同一个 READY 任务并发领取时只能有一个 worker 成功。
2. RUNNING 任务租约过期后可以被 `reclaimExpiredLeases` 回收到 READY。
3. `TaskCheckpointStore` 写入的业务断点可以被新的 Store 实例读回，模拟应用重启后的断点恢复。

如果本机没有 Docker，测试会自动跳过，不影响普通单元测试。

## 5. 本次没有做什么

本次刻意没有做这些事：

- 没有加登录页面。
- 没有加前端 token 输入。
- 没有把 MCP server 认证做进配置。
- 没有引入 LangGraph4j。
- 没有启动系统做端到端联调。

原因是这些都不是当前“本机自用项目尽快补完代码”的必要条件。

## 6. 后续真正需要联调的地方

代码层面已经有入口，但还需要你本机实际环境配合：

- 启动一个真实 MCP server，并确认它支持 `tools/list`、`tools/call`。
- 给内容 Agent 对应的 MCP 工具命名：
  - `content_generate_video`
  - `content_publish`
- PostgreSQL 安装 pgvector，并执行 `db/optional/rag_pgvector.sql`。
- 根据实际 embedding 模型确认向量维度。
- 如果要跑恢复集成测试，需要本机 Docker 可用。
