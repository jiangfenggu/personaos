package com.personaos.security.tool;

/**
 * 一次工具调用的安全裁决请求。
 *
 * <p>由未来的 MCP 客户端或执行 Agent 在真正调用工具<b>之前</b>构造，交给
 * {@link ToolGuard} 裁决。argsSummary 只放可安全记录的摘要，不要放敏感原文。</p>
 *
 * @param toolName 工具名称，例如 {@code read_task_status}、{@code send_message}
 * @param taskId 触发该工具调用的任务 ID，可为空
 * @param agentName 发起调用的 Agent 名称，可为空
 * @param argsSummary 参数摘要（脱敏后），用于审计
 */
public record ToolCallRequest(String toolName, String taskId, String agentName, String argsSummary) {
}
