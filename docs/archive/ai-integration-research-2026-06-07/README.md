# PersonaOS AI Integration Research 2026-06-07

本文档目录用于分析 PersonaOS 如何集成四类 AI 能力：

1. 多 Agent 工作流自动化。
2. 本地优先 AI 助手。
3. Agentic RAG 知识库。
4. 个人/团队 MCP 助手。

## 目录结构

| 文件 | 说明 |
|---|---|
| `personaos-ai-integration-master-plan.md` | 32 个页级章节的总体集成方案。 |
| `open-source-project-analysis.md` | 每个开源项目的详细分析，不只是项目说明。 |
| `personaos-project-design-review-2026-06-07.md` | PersonaOS 当前项目设计问题、风险和完善建议。 |
| `personaos-remediation-roadmap-2026-06-07.md` | 可执行整改路线，按 Epic 和任务拆解。 |
| `personaos-code-completion-plan-2026-06-07.md` | 代码补完计划，按 PR 切分和验收标准组织。 |
| `personaos-architecture-review.html` | 可视化架构审查报告。 |
| `diagrams/architecture-diagrams.md` | Mermaid 架构图、时序图、数据流图。 |
| `repo-notes/clone-status.md` | 拉取状态、路径、异常与处理建议。 |

## 外部项目源码位置

开源项目已按浅克隆方式拉取到：

`C:\projects\personaos\opensource`

其中 `langchain4j` 克隆成功，但 Windows checkout 遇到长路径问题。源码和文档大部分可读，后续若要完整构建，需要开启 Windows 长路径或缩短克隆路径。

## 阅读顺序

1. 先读 `personaos-ai-integration-master-plan.md` 的第 1 到 8 页，理解总体判断。
2. 再读 `personaos-project-design-review-2026-06-07.md`，确认当前项目哪里需要先修。
3. 接着读 `personaos-code-completion-plan-2026-06-07.md`，确认代码补完 PR 顺序。
4. 再读 `personaos-remediation-roadmap-2026-06-07.md`，查看更细的 Epic 任务。
5. 再读 `open-source-project-analysis.md`，逐个确认哪些项目适合主集成、哪些只适合作参考。
6. 最后读 `diagrams/architecture-diagrams.md`，把目标结构映射回现有代码。
