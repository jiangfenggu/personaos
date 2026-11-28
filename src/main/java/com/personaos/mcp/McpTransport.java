package com.personaos.mcp;

import java.util.List;

/**
 * 与单个 MCP Server 通信的传输抽象。
 *
 * <p>把"怎么和 server 说话"抽出来：当前实现是 JSON-RPC over HTTP （{@link HttpJsonRpcMcpTransport}），未来可加 stdio
 * 等传输。上层 {@link McpToolRegistry} 和 {@link McpToolService} 只依赖本接口。
 */
public interface McpTransport {

  /** server 标识名。 */
  String serverName();

  /** 该 server 是否可用（已配置端点）。 */
  boolean enabled();

  /** tools/list 发现该 server 暴露的工具。 */
  List<McpTool> listTools();

  /**
   * tools/call 调用一个工具。
   *
   * @param toolName 工具名
   * @param argumentsJson 入参 JSON 字符串
   * @return 调用结果
   */
  McpToolResult callTool(String toolName, String argumentsJson);

  /** 有界计划不能使用不支持 deadline 的传输；默认拒绝执行，不偷偷忽略预算。 */
  default McpToolResult callTool(String toolName, String argumentsJson, long timeoutMs) {
    return McpToolResult.error("transport does not support bounded tool execution");
  }
}
