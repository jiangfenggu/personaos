# 开源项目拉取状态

拉取时间：2026-06-07
目标目录：`C:\projects\personaos\opensource`

## 已拉取项目

| 项目 | 本地目录 | 状态 |
|---|---|---|
| LangGraph4j | `langgraph4j` | 已拉取 |
| LangGraph | `langgraph` | 已拉取 |
| CrewAI | `crewAI` | 已拉取 |
| AutoGen | `autogen` | 已拉取 |
| OpenAI Agents SDK | `openai-agents-python` | 已拉取 |
| Ollama | `ollama` | 已拉取 |
| llama.cpp | `llama.cpp` | 已拉取 |
| Open WebUI | `open-webui` | 已拉取 |
| LocalAI | `LocalAI` | 已拉取 |
| vLLM | `vllm` | 已拉取 |
| pgvector | `pgvector` | 已拉取 |
| Qdrant | `qdrant` | 已拉取 |
| LlamaIndex | `llama_index` | 已拉取 |
| RAGFlow | `ragflow` | 已拉取 |
| LangChain4j | `langchain4j` | 克隆成功，checkout 受 Windows 长路径影响 |
| MCP Java SDK | `mcp-java-sdk` | 已拉取 |
| MCP Specification | `mcp-specification` | 已拉取 |
| MCP Servers | `mcp-servers` | 已拉取 |

## LangChain4j 长路径问题

`langchain4j` 仓库包含很深的 integration-test 和 service provider 路径。Windows 当前文件系统/Git 设置下出现：

`Filename too long`

建议处理方式：

1. 如果后续只阅读 docs 和核心模块，当前状态已经足够分析。
2. 如果要完整构建，优先把仓库移动到更短路径，例如 `C:\oss\langchain4j`。
3. 如需保留当前位置，需要启用 Windows 长路径策略，并在仓库或全局 Git 配置中启用 `core.longpaths=true`。
