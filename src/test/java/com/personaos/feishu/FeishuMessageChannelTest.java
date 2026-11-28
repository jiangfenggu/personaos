package com.personaos.feishu;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.channel.MessageChannelException;
import com.personaos.channel.OutboundMessageRequest;
import com.personaos.channel.OutboundMessageResult;
import com.personaos.config.PersonaProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeishuMessageChannelTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void fetchesTenantTokenAndSendsMessage() throws Exception {
        AtomicReference<String> authHeader = new AtomicReference<>();
        AtomicReference<String> queryRef = new AtomicReference<>();
        AtomicReference<String> bodyRef = new AtomicReference<>();
        AtomicInteger tokenCalls = new AtomicInteger();
        startServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.endsWith("/tenant_access_token/internal")) {
                tokenCalls.incrementAndGet();
                respond(exchange, 200, "{\"code\":0,\"tenant_access_token\":\"tenant-token\",\"expire\":7200}");
                return;
            }
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            queryRef.set(exchange.getRequestURI().getQuery());
            bodyRef.set(readBody(exchange));
            respond(exchange, 200, "{\"code\":0,\"msg\":\"ok\",\"data\":{\"message_id\":\"mid-1\"}}");
        });
        FeishuMessageChannel channel = channel();

        OutboundMessageResult result = channel.send(
                new OutboundMessageRequest("FEISHU", "ou_x", "hello", "req-fs-1"));

        assertTrue(result.success());
        assertEquals(1, tokenCalls.get());
        assertEquals("Bearer tenant-token", authHeader.get());
        assertEquals("receive_id_type=open_id", queryRef.get());
        assertTrue(bodyRef.get().contains("\"receive_id\":\"ou_x\""));
        assertTrue(bodyRef.get().contains("\"msg_type\":\"text\""));
        assertEquals("mid-1", result.message());
    }

    @Test
    void feishuBusinessErrorBecomesFailure() throws Exception {
        startServer(exchange -> {
            if (exchange.getRequestURI().getPath().endsWith("/tenant_access_token/internal")) {
                respond(exchange, 200, "{\"code\":0,\"tenant_access_token\":\"tenant-token\",\"expire\":7200}");
                return;
            }
            respond(exchange, 200, "{\"code\":999,\"msg\":\"bad receive id\"}");
        });
        FeishuMessageChannel channel = channel();

        MessageChannelException error = assertThrows(MessageChannelException.class,
                () -> channel.send(new OutboundMessageRequest("FEISHU", "bad", "hello", "req-fs-2")));

        assertEquals(200, error.statusCode());
        assertEquals(false, error.retryable());
        assertTrue(error.getMessage().contains("bad receive id"));
    }

    private FeishuMessageChannel channel() {
        PersonaProperties properties = new PersonaProperties();
        properties.getFeishu().setEnabled(true);
        properties.getFeishu().setAppId("app-id");
        properties.getFeishu().setAppSecret("app-secret");
        properties.getFeishu().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.getFeishu().setReceiveIdType("open_id");
        properties.getFeishu().setSendTimeoutMs(2000);
        return new FeishuMessageChannel(properties, new ObjectMapper());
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
