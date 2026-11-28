package com.personaos.mcp;

import com.personaos.config.McpProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * MCP 统一工具注册表。
 *
 * <p>聚合所有已配置 server 的 {@code tools/list}，对外提供统一的工具发现与"按工具名找 server"
 * 的路由。单个 server 发现失败不影响其他 server（逐个 fail-soft）。</p>
 *
 * <p>发现结果带 TTL 快照缓存（{@code personaos.mcp.discovery-cache-ttl-seconds}，默认 60s）：
 * 快照有效期内的路由查找不产生远端 HTTP 往返，避免"每次工具调用都对全部 server 现场
 * tools/list"的放大。查找结果区分三态（FOUND / NOT_FOUND / UNAVAILABLE），server 宕机
 * 不再被压扁成"工具不存在"。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpToolRegistry {

    private final McpTransportProvider transportProvider;
    private final McpProperties mcpProperties;

    /** Publish routes, failures and expiry together; readers never see a partially cleared map. */
    private volatile Snapshot snapshot = new Snapshot(Map.of(), List.of(), java.util.Set.of(), Instant.EPOCH);
    private final Object refreshLock = new Object();

    /** Refresh discovery and expose only unambiguous tool names. */
    public List<McpTool> listTools() {
        synchronized (refreshLock) { return discover(); }
    }

    /** Compatibility view for callers that do not distinguish unavailable discovery. */
    public Optional<McpTransport> transportForTool(String toolName) {
        ToolLookupResult result = lookupTool(toolName);
        return result.status() == ToolLookupResult.Status.FOUND ? Optional.of(result.transport()) : Optional.empty();
    }

    /** Resolve against one immutable snapshot; duplicate names cannot route external actions. */
    public ToolLookupResult lookupTool(String toolName) {
        Snapshot current = snapshot;
        if (!valid(current)) {
            synchronized (refreshLock) {
                if (!valid(snapshot)) discover();
                current = snapshot;
            }
        }
        if (current.ambiguous().contains(toolName)) return ToolLookupResult.unavailable(List.of("ambiguous-tool-name"));
        McpTransport transport = current.routes().get(toolName);
        if (transport != null) return ToolLookupResult.found(transport);
        return current.failed().isEmpty() ? ToolLookupResult.notFound() : ToolLookupResult.unavailable(current.failed());
    }

    /** Invalidate under the refresh lock so a concurrent refresh cannot lose invalidation. */
    public void invalidate() {
        synchronized (refreshLock) {
            snapshot = new Snapshot(Map.of(), List.of(), java.util.Set.of(), Instant.EPOCH);
        }
    }

    private boolean valid(Snapshot value) {
        return mcpProperties.getDiscoveryCacheTtlSeconds() > 0 && Instant.now().isBefore(value.expires());
    }

    private List<McpTool> discover() {
        Map<String, McpTransport> routes = new java.util.HashMap<>();
        List<McpTool> tools = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        java.util.Set<String> ambiguous = new java.util.HashSet<>();
        for (McpTransport transport : transportProvider.active()) {
            try {
                List<McpTool> discovered = transport.listTools();
                if (discovered == null || discovered.stream().anyMatch(t -> t == null || t.name() == null || t.name().isBlank())) {
                    throw new IllegalStateException("Invalid tool discovery");
                }
                for (McpTool tool : discovered) {
                    if (routes.putIfAbsent(tool.name(), transport) != null) ambiguous.add(tool.name());
                    tools.add(tool);
                }
            } catch (Exception e) {
                failed.add(transport.serverName());
                log.warn("[mcp] discovery failed server={} failureType={}", transport.serverName(), e.getClass().getSimpleName());
            }
        }
        ambiguous.forEach(routes::remove);
        snapshot = new Snapshot(Map.copyOf(routes), List.copyOf(failed), java.util.Set.copyOf(ambiguous),
            Instant.now().plusSeconds(Math.max(0, mcpProperties.getDiscoveryCacheTtlSeconds())));
        return tools.stream().filter(t -> !ambiguous.contains(t.name())).toList();
    }

    /** One publication boundary for all routing decisions. */
    private record Snapshot(Map<String, McpTransport> routes, List<String> failed,
                            java.util.Set<String> ambiguous, Instant expires) { }
}
