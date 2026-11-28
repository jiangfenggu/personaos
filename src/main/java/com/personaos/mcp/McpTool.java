package com.personaos.mcp;

/**
 * 一个从 MCP Server 发现的工具。
 *
 * @param name 工具名（用于 tools/call 和 ToolGuard 风险判定）
 * @param description 工具描述
 * @param serverName 来源 server 标识
 * @param inputSchema 入参 JSON Schema（原样 JSON 字符串）
 */
public record McpTool(String name, String description, String serverName, String inputSchema) {
}
