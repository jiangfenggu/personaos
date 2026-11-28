package com.personaos.mcp;

/**
 * 工具调用结果。
 *
 * <p>区分三种情况：成功执行（success）、被安全策略拦截（blocked，未执行）、执行出错（error）。
 * blocked 与 error 都是 success=false，但 blocked 表示"策略不允许"，error 表示"执行失败"。</p>
 *
 * @param success 是否成功执行
 * @param uncertain 执行结果未知，必须核对外部结果，不能自动重试
 * @param blocked 是否被 ToolGuard 拦截（未实际执行）
 * @param content 成功时的返回内容
 * @param error 失败或拦截原因
 * @param pendingId 当被裁决为"需审批"时，挂起的审批记录 ID（供主人后续批准）
 */
public record McpToolResult(boolean success, boolean blocked, String content, String error, Long pendingId,
                            boolean uncertain) {
    /** 兼容已有明确成功/失败结果；传输结果未知时必须使用 uncertain 工厂。 */
    public McpToolResult(boolean success, boolean blocked, String content, String error, Long pendingId) {
        this(success, blocked, content, error, pendingId, false);
    }

    /** 请求可能已经产生副作用，调用方必须核对，不能自动重发。 */
    public static McpToolResult uncertain(String reason) {
        return new McpToolResult(false, false, null, reason, null, true);
    }
    /**
     * 构造成功结果。
     *
     * @param content 工具输出文本
     * @return 成功结果
     */

    public static McpToolResult ok(String content) {
        return new McpToolResult(true, false, content, null, null);
    }
    /**
     * 构造错误结果。
     *
     * @param error 错误信息
     * @return 错误结果
     */

    public static McpToolResult error(String error) {
        return new McpToolResult(false, false, null, error, null);
    }
    /**
     * 构造被安全策略拦截的结果。
     *
     * @param reason 拦截原因
     * @return 拦截结果
     */

    public static McpToolResult blocked(String reason) {
        return new McpToolResult(false, true, null, reason, null);
    }

    /** 工具需主人审批：已挂起，未执行。 */
    public static McpToolResult pendingApproval(Long pendingId) {
        return new McpToolResult(false, true, null, "requires owner approval", pendingId);
    }
}
