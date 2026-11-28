# PersonaOS 代码补完计划

日期：2026-06-07
目标：在不推翻现有架构的前提下，把 PersonaOS 从当前 MVP 补完到可承载多 Agent、本地 AI、RAG、MCP 的稳定内核。

## 基线

当前项目已经具备：

1. Spring Boot 3.2 / Java 17 主服务。
2. Redis 任务队列。
3. PostgreSQL `task_snapshot` 状态快照。
4. `task_run` / `task_event` 运行审计。
5. `AgentWorker` 与 `SocialAgentWorker`。
6. 平台无关 `MessageChannel` 和 `MessageDeliveryService`。
7. 草稿审批 `DraftService`。
8. 长期记忆一期：memory item、evidence、profile、recall log、identity mapping。
9. 测试基线：`mvn test` 已通过，62 tests, 0 failures。

## 总体补完顺序

不要同时做 RAG、MCP、多 Agent 和本地模型。推荐顺序：

```text
运行时可靠化
-> Agent seam 加深
-> AI Router provider 化
-> 上下文拼装统一
-> 草稿审批持久化
-> 本地 Ollama 接入
-> pgvector RAG
-> MCP 只读工具
-> 多 Agent workflow 正式化
```

## 阶段 1：运行时可靠化

### 目标

让任务执行从“Redis pop + Worker 消费”升级到“PostgreSQL claim + lease + Redis wakeup”。

### 要补的代码

1. 新增 `RuntimeProperties`
   - 文件：`src/main/java/com/personaos/config/RuntimeProperties.java`
   - 配置：worker enabled、thread pool size、poll interval、lease seconds。

2. 改造 `TaskWorker`
   - 文件：`src/main/java/com/personaos/runtime/TaskWorker.java`
   - 把固定线程池改为配置。
   - 增加 `@PreDestroy`。
   - 保留现有 `processTask`，但让它后续可被 dispatcher 调用。

3. 新增 `TaskDispatcher`
   - 文件：`src/main/java/com/personaos/runtime/TaskDispatcher.java`
   - 只负责扫描、claim、lease、投递执行。

4. 扩展 `TaskSnapshotStore`
   - 增加 `claimReadyTask`。
   - 增加 `releaseExpiredLeases`。
   - 增加 `heartbeat`。

5. 新增迁移
   - 文件：`src/main/resources/db/migration/V4__add_task_dispatcher_fields.sql`
   - 字段：`priority`、`scheduled_at`、`claimed_by`、`lease_expires_at`、`current_run_id`、`last_heartbeat_at`、`resource_key`。

### 测试

1. `TaskDispatcherTest`
   - 同一任务只能被 claim 一次。
   - lease 过期后可重新 claim。

2. `TaskWorkerLifecycleTest`
   - worker disabled 不启动。
   - 关闭时线程池释放。

3. `TaskSnapshotStoreClaimTest`
   - 验证 SQL claim 条件。

## 阶段 2：Agent seam 加深

### 目标

让 Agent 不只是 `supports/run`，而是能声明能力、风险、lane、并发和资源锁。

### 要补的代码

1. 新增 `AgentDescriptor`
   - 文件：`src/main/java/com/personaos/agent/AgentDescriptor.java`
   - 字段：name、lane、supportedTaskTypes、maxConcurrency、defaultRisk、requiresApprovalByDefault、resourceLockTypes。

2. 新增 `RiskLevel`
   - 文件：`src/main/java/com/personaos/security/RiskLevel.java`
   - 值：`L0_READ_PUBLIC`、`L1_READ_PRIVATE`、`L2_GENERATE_DRAFT`、`L3_EXTERNAL_WRITE`、`L4_DANGEROUS`。

3. 改造 `AgentWorker`
   - `AgentDescriptor descriptor();`
   - 删除或默认化 `supports()`。

4. 改造 `SocialAgentWorker`
   - 返回 `social` lane descriptor。

5. 新增 `OwnerCommandAgentWorker`
   - 文件：`src/main/java/com/personaos/agent/OwnerCommandAgentWorker.java`
   - 把 `TaskWorker.handleOwnerCommandTask` 迁出。

### 测试

1. `AgentDescriptorTest`
2. `OwnerCommandAgentWorkerTest`
3. 更新 `TaskWorkerTest`，只验证分发，不验证 owner command 业务细节。

## 阶段 3：AI Router provider 化

### 目标

为本地优先 AI、云端降级、成本记录和多模型扩展打基础。

### 要补的代码

1. 新增 `AiProvider`
   - 文件：`src/main/java/com/personaos/ai/AiProvider.java`

2. 新增 `AiRequest`
   - 文件：`src/main/java/com/personaos/ai/AiRequest.java`
   - 字段：taskId、agentName、systemPrompt、userMessage、privacyLevel、qualityTier、allowCloud、metadata。

3. 新增 `AiCapability`
   - chat、embedding、tool_call、vision。

4. 改造 `ClaudeService`、`DeepSeekService`
   - 变成 provider adapter。

5. 改造 `AiRouterService`
   - 注入 `List<AiProvider>`。
   - 按 request 选择 provider。
   - 增加 fallback。

6. 新增 `AiRequestLog`
   - 表：`ai_request_log`
   - 记录 provider、model、latency、success、error、taskId。

### 测试

1. `AiRouterServiceTest`
2. `ClaudeProviderTest`
3. `DeepSeekProviderTest`
4. AI provider 不可用时的 fallback 测试。

## 阶段 4：上下文拼装统一

### 目标

避免社交历史、长期记忆、RAG、MCP 工具结果直接拼字符串进 prompt。

### 要补的代码

1. 新增 `ContextBlock`
   - 文件：`src/main/java/com/personaos/context/ContextBlock.java`

2. 新增 `ContextAssembler`
   - 文件：`src/main/java/com/personaos/context/ContextAssembler.java`
   - 负责排序、裁剪、预算、来源标注。

3. 改造 `LongTermMemoryService`
   - 增加 `recallBlocksForMessage`。
   - 旧的 `buildContextForMessage` 暂时保留兼容。

4. 改造 `SocialMessageHandler`
   - 不再手动拼 `complexContext`。
   - 调用 `ContextAssembler`。

5. 新增 `context_injection_log`
   - 记录进入 prompt 的 block。

### 测试

1. `ContextAssemblerTest`
2. 超长历史裁剪测试。
3. memory/RAG block 隔离测试。

## 阶段 5：草稿审批持久化

### 目标

让草稿审批不仅存在 Redis，也能长期审计和恢复。

### 要补的代码

1. 新增表 `draft_message`
   - 文件：`V6__add_draft_message_table.sql`
   - 字段：draft_uuid、short_code、task_id、channel、to_id、original_content、draft_content、status、expires_at、handled_at。

2. 新增 `DraftMessageMapper`
   - 文件：`src/main/java/com/personaos/approval/mapper/DraftMessageMapper.java`

3. 改造 `DraftService`
   - Redis 只做 TTL 缓存。
   - DB 做事实源。
   - 通知失败进入 `NOTIFY_FAILED`，不直接丢失草稿。

4. 新增重新通知接口
   - `POST /api/drafts/{id}/notify`

### 测试

1. Redis 清空后 DB 仍能查草稿。
2. 网关失败时状态为 `NOTIFY_FAILED`。
3. 重新通知成功后状态恢复。

## 阶段 6：本地 Ollama 接入

### 目标

实现本地优先 AI 的第一版。

### 要补的代码

1. 新增 `OllamaProvider`
   - 文件：`src/main/java/com/personaos/ai/OllamaProvider.java`

2. 新增配置
   - `personaos.ai.ollama.enabled`
   - `personaos.ai.ollama.base-url`
   - `personaos.ai.ollama.chat-model`
   - `personaos.ai.ollama.embedding-model`

3. 新增 health check
   - `GET /api/ai/providers`

4. 更新 `AiRouterService`
   - 隐私任务优先 Ollama。

### 测试

1. Mock Ollama API chat。
2. Ollama 不可用时返回明确错误。
3. allowCloud=false 时不降级云端。

## 阶段 7：pgvector RAG 第一版

### 目标

让 PersonaOS 能导入 docs，并通过 Agentic RAG 带引用回答。

### 要补的代码

1. Docker / SQL
   - PostgreSQL 增加 pgvector。
   - 新增 `V7__add_knowledge_rag_tables.sql`。

2. 新增模型
   - `KnowledgeSource`
   - `KnowledgeDocument`
   - `KnowledgeChunk`
   - `RagRecallLog`

3. 新增服务
   - `DocumentIngestionService`
   - `DocumentChunker`
   - `EmbeddingService`
   - `KnowledgeRetriever`
   - `RagAnswerService`

4. 新增 Agent
   - `RagAgentWorker`
   - task type：`RAG_QUERY`

5. 新增 API
   - `POST /api/knowledge/ingest`
   - `POST /api/knowledge/query`

### 测试

1. 导入 markdown 文档。
2. 查询能返回 chunk 和 source。
3. 不跨 owner/workspace 召回。

## 阶段 8：MCP 只读工具

### 目标

先接只读 MCP，验证工具发现、调用、审计、风险策略。

### 要补的代码

1. 引入 MCP Java SDK。
2. 新增 `McpServerConfig`。
3. 新增 `McpClientRegistry`。
4. 新增 `McpToolRegistry`。
5. 新增 `ToolRiskPolicy`。
6. 新增 `McpToolCallLog`。
7. 新增 `McpToolAgentWorker`。

### 第一批只读工具

1. PersonaOS task query。
2. PersonaOS memory query。
3. PersonaOS knowledge query。
4. 受限 filesystem read-only。

### 暂不做

1. shell 执行。
2. 任意文件写入。
3. 外部账号写操作。
4. 自动发消息。

## 最小 PR 切分

### PR 1：运行时小修

1. `RuntimeProperties`
2. `TaskWorker` 配置化
3. `@PreDestroy`
4. Task ID 改完整 UUID/ULID
5. 测试

### PR 2：AgentDescriptor

1. `AgentDescriptor`
2. `RiskLevel`
3. `OwnerCommandAgentWorker`
4. 更新 `TaskWorker`
5. 测试

### PR 3：AiProvider

1. `AiProvider`
2. `AiRequest`
3. Claude/DeepSeek adapter
4. `AiRouterService` 重构
5. 测试

### PR 4：ContextAssembler

1. `ContextBlock`
2. `ContextAssembler`
3. `SocialMessageHandler` 简化
4. 记忆 block 兼容
5. 测试

### PR 5：Draft DB

1. `draft_message` 表
2. mapper
3. `DraftService` DB + Redis 双写
4. notify failed 状态
5. 测试

### PR 6：Ollama

1. `OllamaProvider`
2. 配置
3. health API
4. router 接入
5. 测试

## 验收标准

1. 每个 PR 都必须 `mvn test` 通过。
2. Flyway 从空库启动成功。
3. Runtime 崩溃恢复有测试。
4. AI provider 不可用时有明确降级或失败策略。
5. 高风险动作必须进入审批。
6. RAG 和长期记忆不混表、不跨 owner 召回。
7. MCP 只读先行，写操作后置。

## 不做事项

1. 不一次性接 CrewAI/AutoGen sidecar。
2. 不在没有 ToolRiskPolicy 前接真实 MCP 写操作。
3. 不在没有 ContextAssembler 前把 RAG 结果直接塞 prompt。
4. 不在运行时 lease 前做复杂多 Agent 并发。
5. 不直接把 Python RAG 框架嵌入 Java 主进程。

## 下一个最推荐动作

先做 PR 1：运行时小修。它改动范围小，但能马上降低后续所有 AI 能力集成风险。
