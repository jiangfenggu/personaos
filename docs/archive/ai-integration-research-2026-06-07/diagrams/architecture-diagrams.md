# PersonaOS AI 集成架构图

## 目标总体架构

```mermaid
flowchart TB
    subgraph Channels["消息与入口层"]
        Wechat["Wechat Channel"]
        Telegram["Telegram Channel"]
        Feishu["Feishu Channel"]
        Console["Console API"]
        MCPIn["MCP Client Requests"]
    end

    subgraph Core["PersonaOS Java Core"]
        Router["AiRouterService"]
        Dispatcher["TaskDispatcher"]
        Policy["Security / Approval / Governance"]
        Events["TaskRun / TaskEvent"]
        Memory["LongTerm Memory"]
        Rag["Knowledge RAG"]
        Registry["Skill & Tool Registry"]
    end

    subgraph Agents["Agent Lanes"]
        Social["SocialAgentWorker"]
        Research["ResearchAgentWorker"]
        Content["ContentAgentWorker"]
        Execution["ExecutionAgentWorker"]
        RagAgent["RagAgentWorker"]
        McpAgent["McpToolAgentWorker"]
    end

    subgraph LocalAI["Local-first AI Runtime"]
        Ollama["Ollama"]
        LocalAIService["LocalAI"]
        LlamaCpp["llama.cpp server"]
    end

    subgraph Knowledge["Knowledge Stores"]
        Postgres["PostgreSQL"]
        PgVector["pgvector"]
        Redis["Redis wakeup/cache"]
        Qdrant["Qdrant optional"]
    end

    subgraph MCP["MCP Layer"]
        PersonaMcpServer["PersonaOS MCP Server"]
        ExternalMcpServers["External MCP Servers"]
        JavaSdk["MCP Java SDK"]
    end

    Channels --> Dispatcher
    Dispatcher --> Agents
    Agents --> Router
    Router --> LocalAI
    Router --> CloudModels["Claude / DeepSeek / OpenAI-compatible"]
    Agents --> Rag
    Agents --> Memory
    Agents --> Registry
    Registry --> MCP
    MCP --> Policy
    Policy --> Events
    Rag --> PgVector
    Rag --> Postgres
    Memory --> Postgres
    Dispatcher --> Redis
    Dispatcher --> Postgres
```

## 任务执行时序

```mermaid
sequenceDiagram
    autonumber
    participant Channel as Message Channel
    participant API as PersonaOS API
    participant DB as PostgreSQL
    participant Redis as Redis Signal
    participant Dispatcher as TaskDispatcher
    participant Agent as AgentWorker
    participant Router as AiRouterService
    participant Tool as RAG / MCP / Local Model
    participant Audit as TaskRun / TaskEvent

    Channel->>API: inbound message or command
    API->>DB: insert task_snapshot(QUEUED)
    API->>Redis: publish wakeup signal
    Dispatcher->>DB: claim READY task with lease
    Dispatcher->>Audit: create task_run
    Dispatcher->>Agent: run(TaskRunContext)
    Agent->>Router: request model decision
    Router->>Tool: local model, RAG, or MCP call
    Tool-->>Router: result
    Router-->>Agent: model/tool response
    Agent->>Audit: append task_event
    Agent-->>Dispatcher: AgentRunResult
    Dispatcher->>DB: update task state
    Dispatcher->>Audit: finish task_run
```

## RAG 数据流

```mermaid
flowchart LR
    Source["Docs / Chat / Files / URLs"] --> Ingest["DocumentIngestionService"]
    Ingest --> Parse["Parser / Normalizer"]
    Parse --> Chunk["Chunker"]
    Chunk --> Embed["Embedding Provider"]
    Embed --> Store["document_chunk + pgvector"]
    Query["Agent Query"] --> Retrieve["Hybrid Retriever"]
    Retrieve --> Store
    Retrieve --> Rerank["Reranker"]
    Rerank --> Budget["Context Budgeter"]
    Budget --> Prompt["Prompt Assembly"]
    Prompt --> Model["AiRouterService"]
```

## MCP 安全调用链

```mermaid
flowchart TB
    Agent["McpToolAgentWorker"] --> Registry["McpToolRegistry"]
    Registry --> Policy["Tool Risk Policy"]
    Policy -->|L0/L1| Call["tools/call"]
    Policy -->|L2/L3| Approval["Draft / Owner Approval"]
    Approval --> Call
    Call --> Client["MCP Java Client"]
    Client --> Server["External or PersonaOS MCP Server"]
    Server --> Result["Tool Result"]
    Result --> Audit["task_event + mcp_tool_call_log"]
```
