# 1. 认识 Agent 与项目结构

## 学习目标与前置知识

需要知道接口、依赖注入、HTTP 和数据库事务。本章帮助你区分“调用了一次模型”和“构建了一个可交付的 Agent”。

| 概念 | 在项目里的含义 | 入口 |
| --- | --- | --- |
| LLM | 根据上下文生成文本或结构化计划 | `AiRouterService` |
| Workflow | 预先知道步骤的流程，例如三步研究 | `DagPlanEngine.research()` |
| Agent | 接受目标/任务，选择能力并产生可观察结果的业务执行单元 | `AgentWorker` |
| Tool | 有名称、参数及副作用的能力 | `McpToolService` |
| MCP | 发现和调用工具的协议，不自动赋予权限 | `McpTransport` |
| Runtime | 记录、领取、恢复和终结任务的工程层 | `TaskWorker` / `TaskSnapshotStore` |

```mermaid
flowchart LR
    User[主人提交目标] --> Queue[持久化接收]
    Queue --> Worker[Worker 原子领取]
    Worker --> Agent[Agent 业务逻辑]
    Agent --> Router[AI 路由]
    Agent --> Tools[工具安全与审批]
    Agent --> Memory[记忆与知识]
    Agent --> Result[可审阅结果]
    Result --> Store[持久状态和运行记录]
```

## 阅读与调试顺序

1. [AgentWorker](../../src/main/java/com/personaos/agent/AgentWorker.java)：`supports` 和 `run` 是业务接入运行时的契约。
2. [TaskRunContext](../../src/main/java/com/personaos/agent/TaskRunContext.java)：关注 payload 与 leaseOwner 的不同来源。
3. [TaskWorker](../../src/main/java/com/personaos/runtime/TaskWorker.java)：在 `runClaimed`、`resolveHandler` 和 `applyResult` 打断点。
4. [DagPlanEngine](../../src/main/java/com/personaos/orchestration/DagPlanEngine.java)：观察计划、模型和 Runner 如何协作。

输入是一份有 taskId、taskType、payload 的任务。输出是 `AgentRunResult`，描述完成、失败或挂起。
Worker 不需要知道视频或报告如何生成，只需要知道是否继续调度。这是接口分层的价值。

## 实验

```powershell
mvn test '-Dtest=TaskWorkerTest'
```

观察 `leaseLost` 为 true 时旧执行结果被拒绝。再阅读 `BusinessRecoveryPostgresIntegrationTest` 中研究流程测试，比较业务结果与运行时结果。

失败实验：构造未知 taskType。预期是明确失败，不随机选一个 Agent 处理，也不能默认执行工具。

## 自检

- 为什么 `AgentWorker` 的实现数量不等于“多个独立进程”？
- `AiRouterService` 返回一段文本后，谁对权限、重试和状态负责？
- 为什么 MCP 工具描述中的 `readOnlyHint` 不能替代服务端风险策略？

下一章：[消息与风险复核](02-message-and-review.md)。
