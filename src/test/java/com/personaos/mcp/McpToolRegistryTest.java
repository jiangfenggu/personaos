package com.personaos.mcp;

import com.personaos.config.McpProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpToolRegistryTest {

    private final McpTransportProvider provider = mock(McpTransportProvider.class);
    private final McpProperties properties = new McpProperties();
    private final McpToolRegistry registry = new McpToolRegistry(provider, properties);

    @Test
    void duplicateNamesCannotRouteToAnArbitraryServer() {
        var first = transport("a", new McpTool("write", "", "a", "{}"));
        var second = transport("b", new McpTool("write", "", "b", "{}"));
        when(provider.active()).thenReturn(List.of(first, second));
        assertTrue(registry.listTools().isEmpty());
        assertEquals(ToolLookupResult.Status.UNAVAILABLE, registry.lookupTool("write").status());
    }

    @Test
    void aggregatesToolsFromAllTransports() {
        McpTransport t1 = transport("s1", new McpTool("read_a", "", "s1", "{}"));
        McpTransport t2 = transport("s2", new McpTool("read_b", "", "s2", "{}"));
        when(provider.active()).thenReturn(List.of(t1, t2));

        List<McpTool> tools = registry.listTools();

        assertEquals(2, tools.size());
    }

    @Test
    void routesToolToOwningTransport() {
        McpTransport t1 = transport("s1", new McpTool("read_a", "", "s1", "{}"));
        when(provider.active()).thenReturn(List.of(t1));

        assertTrue(registry.transportForTool("read_a").isPresent());
        assertTrue(registry.transportForTool("unknown").isEmpty());
    }

    @Test
    void snapshotCacheAvoidsRepeatedDiscovery() {
        McpTransport t1 = transport("s1", new McpTool("read_a", "", "s1", "{}"));
        when(provider.active()).thenReturn(List.of(t1));

        // 第一次查找触发发现并建快照，后续命中快照不再调 listTools。
        assertEquals(ToolLookupResult.Status.FOUND, registry.lookupTool("read_a").status());
        assertEquals(ToolLookupResult.Status.FOUND, registry.lookupTool("read_a").status());
        assertEquals(ToolLookupResult.Status.FOUND, registry.lookupTool("read_a").status());

        verify(t1, times(1)).listTools();
    }

    @Test
    void invalidateForcesRefresh() {
        McpTransport t1 = transport("s1", new McpTool("read_a", "", "s1", "{}"));
        when(provider.active()).thenReturn(List.of(t1));

        registry.lookupTool("read_a");
        registry.invalidate();
        registry.lookupTool("read_a");

        verify(t1, times(2)).listTools();
    }

    @Test
    void allServersFailingYieldsUnavailableNotNotFound() {
        McpTransport broken = mock(McpTransport.class);
        when(broken.serverName()).thenReturn("s1");
        when(broken.listTools()).thenThrow(new RuntimeException("connection refused"));
        when(provider.active()).thenReturn(List.of(broken));

        ToolLookupResult result = registry.lookupTool("read_a");

        // server 宕机时不能断定工具不存在，必须返回 UNAVAILABLE 而不是 NOT_FOUND。
        assertEquals(ToolLookupResult.Status.UNAVAILABLE, result.status());
        assertEquals(List.of("s1"), result.failedServers());
    }

    @Test
    void healthyRefreshWithoutToolYieldsNotFound() {
        McpTransport t1 = transport("s1", new McpTool("read_a", "", "s1", "{}"));
        when(provider.active()).thenReturn(List.of(t1));

        assertEquals(ToolLookupResult.Status.NOT_FOUND, registry.lookupTool("unknown").status());
    }

    @Test
    void emptyWhenNoTransports() {
        when(provider.active()).thenReturn(List.of());
        assertTrue(registry.listTools().isEmpty());
    }

    private McpTransport transport(String serverName, McpTool... tools) {
        McpTransport transport = mock(McpTransport.class);
        when(transport.serverName()).thenReturn(serverName);
        when(transport.listTools()).thenReturn(List.of(tools));
        return transport;
    }
}
