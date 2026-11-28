/**
 * MCP 是工具协议，安全策略和人工授权属于 PersonaOS 业务层。
 *
 * <p>调用顺序：McpToolService → ToolGuard → ToolApprovalService（需要时）→ McpTransport。
 * 传输不透明重试外部写。PENDING/PREPARING 还没有外发；EXECUTING 之后异常进入 UNCERTAIN， 人工核对绑定
 * executionToken。事件仅加速消费，恢复任务按持久状态重投。 学习材料：docs/learning/04-tools-and-approval.md。
 */
package com.personaos.mcp;
