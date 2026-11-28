package com.personaos.mcp;

import java.util.List;

/**
 * 工具路由查找的三态结果。
 *
 * <p>把"工具确实不存在"（NOT_FOUND）与"有 server 发现失败、无法断定"（UNAVAILABLE）
 * 区分开：前者可以放心落终态，后者应保持可重试——否则 server 短暂宕机会把已批准的
 * 审批永久作废。</p>
 *
 * @param status 查找结果状态
 * @param transport 命中的传输；仅 FOUND 时非空
 * @param failedServers 本次发现中失败的 server 名称；用于日志与排障
 */
public record ToolLookupResult(Status status, McpTransport transport, List<String> failedServers) {

    public enum Status {
        /** 找到拥有该工具的 server。 */
        FOUND,
        /** 所有 server 发现成功且均不拥有该工具。 */
        NOT_FOUND,
        /** 至少一个 server 发现失败且已成功的 server 都不拥有该工具——无法断定工具不存在。 */
        UNAVAILABLE
    }

    public static ToolLookupResult found(McpTransport transport) {
        return new ToolLookupResult(Status.FOUND, transport, List.of());
    }

    public static ToolLookupResult notFound() {
        return new ToolLookupResult(Status.NOT_FOUND, null, List.of());
    }

    public static ToolLookupResult unavailable(List<String> failedServers) {
        return new ToolLookupResult(Status.UNAVAILABLE, null, failedServers);
    }
}
