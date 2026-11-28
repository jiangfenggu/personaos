# 4. 工具、权限与人工审批

## 学习目标与前置知识

理解 HTTP 请求可能“服务端已经成功，客户端没有收到响应”。Agent 安全的难点往往发生在这个窗口。

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> PREPARING: 主人批准并领取 token
    PREPARING --> EXECUTING: 持久化外发边界
    PREPARING --> PENDING: 准备失败，尚未外发
    EXECUTING --> EXECUTED: 明确成功
    EXECUTING --> FAILED: 明确失败
    EXECUTING --> UNCERTAIN: 断线或崩溃
    UNCERTAIN --> EXECUTED: 人工确认成功
    UNCERTAIN --> FAILED: 人工确认失败
    UNCERTAIN --> PENDING: 确认未执行，重新开放审批
```

## 源码与断点

- [McpToolService](../../src/main/java/com/personaos/mcp/McpToolService.java)：每次工具调用必须先经过 ToolGuard。
- [ToolApprovalStore](../../src/main/java/com/personaos/mcp/ToolApprovalStore.java)：条件更新、执行 token 和状态历史。
- [ToolApprovalService](../../src/main/java/com/personaos/mcp/ToolApprovalService.java)：`reserve`、`begin`、外发、`settle` 的顺序。
- [StreamableHttpMcpTransport](../../src/main/java/com/personaos/mcp/StreamableHttpMcpTransport.java)：初始化、会话、分页和 JSON/SSE。

工具名称与风险使用显式策略映射；陌生工具默认需要批准。JSON Schema 描述参数，不描述用户授权。
目前动态计划使用明确支持的 Schema 子集；未知约束会拒绝，而非忽略后继续执行。

## 关键输入输出

调用包含 toolName、arguments、taskId、agentName、稳定 operationKey。
同一个 operationKey 不允许换参数；这保证你批准的是页面上看到的那次动作。
`McpToolResult` 区分 success、blocked、pendingId 与 uncertain。`uncertain=true` 的正确处理是核对远端结果。

Streamable HTTP 会发送 initialize 和 initialized 通知。工具列表可翻页，调用响应可以是 JSON 或 SSE。
会话过期时重新发现可以建立新会话，但工具写调用不能自动重放。

## 实验与验收

```powershell
mvn test '-Dtest=McpToolServiceTest,ToolApprovalServiceTest,ToolApprovalStoreTest,StreamableHttpMcpTransportTest'
```

在 HTTP 测试服务器中断开发生外发后的响应，预期 UNCERTAIN；重复点击批准不能再调用一次工具。
在控制台核对时需要对应 executionToken 和说明；旧页面的 token 应被拒绝。

实际本地媒体工具也经过这条链。生成视频与发布到作品库是两次独立审批，批准视频不代表批准发布。
