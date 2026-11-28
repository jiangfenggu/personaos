package com.personaos.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpJsonRpcMcpTransportTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void listToolsSendsJsonRpcToolsListAndParsesTools() throws Exception {
        AtomicReference<String> bodyRef = new AtomicReference<>();
        startServer(exchange -> {
            bodyRef.set(readBody(exchange));
            respond(exchange, 200, """
                    {"jsonrpc":"2.0","id":1,"result":{"tools":[
                      {"name":"read_status","description":"Read status","inputSchema":{"type":"object"}}
                    ]}}
                    """);
        });
        HttpJsonRpcMcpTransport transport = transport();

        List<McpTool> tools = transport.listTools();

        assertEquals(1, tools.size());
        assertEquals("read_status", tools.get(0).name());
        assertTrue(bodyRef.get().contains("\"method\":\"tools/list\""));
    }

    @Test
    void callToolSendsJsonRpcToolsCallAndParsesTextContent() throws Exception {
        AtomicReference<String> bodyRef = new AtomicReference<>();
        startServer(exchange -> {
            bodyRef.set(readBody(exchange));
            respond(exchange, 200, """
                    {"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"done"}]}}
                    """);
        });
        HttpJsonRpcMcpTransport transport = transport();

        McpToolResult result = transport.callTool("read_status", "{\"taskId\":\"t1\"}");

        assertTrue(result.success());
        assertEquals("done", result.content());
        assertTrue(bodyRef.get().contains("\"method\":\"tools/call\""));
        assertTrue(bodyRef.get().contains("\"name\":\"read_status\""));
        assertTrue(bodyRef.get().contains("\"taskId\":\"t1\""));
    }

    @Test
    void callToolReturnsErrorForRpcError() throws Exception {
        startServer(exchange -> respond(exchange, 200, """
                {"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"tool failed"}}
                """));
        HttpJsonRpcMcpTransport transport = transport();

        McpToolResult result = transport.callTool("broken", "{}");

        assertFalse(result.success());
        assertTrue(result.error().contains("MCP RPC tools/call failed"));
    }

    @Test
    void mismatchedResponseIsUnknownNotSuccessful() throws Exception {
        startServer(exchange -> respond(exchange, 200,
            "{\"jsonrpc\":\"2.0\",\"id\":99,\"result\":{\"content\":[]}}"));
        assertTrue(transport().callTool("write", "{}").uncertain());
    }

    @Test
    void malformedToolResultIsUnknown() throws Exception {
        startServer(exchange -> respond(exchange, 200,
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}"));
        assertTrue(transport().callTool("write", "{}").uncertain());
    }

    @Test
    void redirectsAreNotFollowedOrRetried() throws Exception {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        startServer(exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().set("Location", "/again");
            respond(exchange, 307, "redirect");
        });
        assertTrue(transport().callTool("write", "{}").uncertain());
        assertEquals(1, requests.get());
    }

    @Test
    void invalidArgumentsNeverReachNetwork() throws Exception {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        startServer(exchange -> { requests.incrementAndGet(); respond(exchange, 500, "unexpected"); });
        var result = transport().callTool("write", "{} {}");
        assertFalse(result.success());
        assertFalse(result.uncertain());
        assertEquals(0, requests.get());
    }

    private HttpJsonRpcMcpTransport transport() {
        return new HttpJsonRpcMcpTransport("local", "http://127.0.0.1:" + server.getAddress().getPort(),
                new ObjectMapper());
    }

    private void startServer(ExchangeHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                handler.handle(exchange);
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    private String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @FunctionalInterface
    private interface ExchangeHandler {
        void handle(HttpExchange exchange) throws IOException;
    }
}
