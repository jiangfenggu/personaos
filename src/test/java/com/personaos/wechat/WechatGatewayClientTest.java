package com.personaos.wechat;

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

class WechatGatewayClientTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendIncludesRequestIdAndReturnsResult() throws Exception {
        AtomicReference<String> bodyRef = new AtomicReference<>();
        startServer(exchange -> {
            bodyRef.set(readBody(exchange));
            respond(exchange, 200, "ok");
        });
        WechatGatewayClient client = client();

        OutboundMessageResult result = client.send(
                new OutboundMessageRequest("WECHAT", "friend", "hello", "req-1"));

        assertTrue(result.success());
        assertEquals(200, result.statusCode());
        assertEquals("req-1", result.requestId());
        assertTrue(bodyRef.get().contains("\"requestId\":\"req-1\""));
    }

    @Test
    void fourHundredDoesNotRetry() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        startServer(exchange -> {
            calls.incrementAndGet();
            respond(exchange, 400, "bad request");
        });
        WechatGatewayClient client = client();

        MessageChannelException error = assertThrows(MessageChannelException.class,
                () -> client.send(new OutboundMessageRequest("WECHAT", "friend", "hello", "req-2")));

        assertEquals(1, calls.get());
        assertEquals(400, error.statusCode());
        assertEquals(false, error.retryable());
    }

    @Test
    void fiveHundredRetriesAndCanSucceed() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        startServer(exchange -> {
            int call = calls.incrementAndGet();
            if (call == 1) {
                respond(exchange, 500, "temporary");
                return;
            }
            respond(exchange, 200, "ok");
        });
        WechatGatewayClient client = client();

        OutboundMessageResult result = client.send(
                new OutboundMessageRequest("WECHAT", "friend", "hello", "req-3"));

        assertEquals(2, calls.get());
        assertEquals(2, result.attempts());
        assertEquals(200, result.statusCode());
    }

    private WechatGatewayClient client() {
        return client(true);
    }

    @Test
    void unknownGatewayIdempotencyDisablesAutomaticRetry() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        startServer(exchange -> {
            calls.incrementAndGet();
            respond(exchange, 500, "possibly sent");
        });
        assertThrows(MessageChannelException.class, () -> client(false).send(
                new OutboundMessageRequest("WECHAT", "friend", "hello", "uncertain")));
        assertEquals(1, calls.get());
    }

    private WechatGatewayClient client(boolean idempotent) {
        return client(idempotent, false);
    }

    private WechatGatewayClient client(boolean idempotent, boolean strict) {
        PersonaProperties properties = new PersonaProperties();
        properties.getWechat().setGatewayUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.getWechat().setSendTimeoutMs(2000);
        properties.getWechat().setMaxRetries(3);
        properties.getWechat().setGatewayIdempotent(idempotent);
        properties.getWechat().setGatewayStrictResponse(strict);
        if (strict) properties.getWechat().setGatewayToken("outbound-test-token");
        return new WechatGatewayClient(properties, new ObjectMapper());
    }

    @Test
    void strictGatewayRequiresMatchingReceiptAndUsesSeparateToken() throws Exception {
        AtomicReference<String> token = new AtomicReference<>();
        startServer(exchange -> {
            token.set(exchange.getRequestHeaders().getFirst("X-PersonaOS-Gateway-Token"));
            respond(exchange, 200, "{\"status\":\"SENT\",\"requestId\":\"strict-1\"}");
        });
        assertTrue(client(false, true).send(
                new OutboundMessageRequest("WECHAT", "friend", "hello", "strict-1")).success());
        assertEquals("outbound-test-token", token.get());
    }

    @Test
    void strictGatewayNeverTreatsSimulationOrMalformedReceiptAsSent() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        startServer(exchange -> respond(exchange, 200, body.get()));
        for (String receipt : new String[]{"ok", "null", "{}",
                "{\"status\":\"SIMULATED\",\"requestId\":\"strict-2\"}",
                "{\"status\":\"SENT\",\"requestId\":\"another-send\"}"}) {
            body.set(receipt);
            MessageChannelException error = assertThrows(MessageChannelException.class, () ->
                    client(true, true).send(new OutboundMessageRequest("WECHAT", "friend", "hello", "strict-2")));
            assertEquals(0, error.statusCode());
            assertEquals(false, error.retryable());
        }
    }

    @Test
    void strictUnknownReceiptDoesNotRetryEvenWhenIdempotencyEnabled() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        startServer(exchange -> {
            calls.incrementAndGet();
            respond(exchange, 503, "{\"status\":\"UNKNOWN\",\"requestId\":\"strict-3\"}");
        });
        MessageChannelException error = assertThrows(MessageChannelException.class, () ->
                client(true, true).send(new OutboundMessageRequest("WECHAT", "friend", "hello", "strict-3")));
        assertEquals(1, calls.get());
        assertEquals(0, error.statusCode());
        assertEquals(false, error.retryable());
    }

    @Test
    void redirectsCannotForwardGatewayTokenOrSendBody() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        startServer(exchange -> {
            calls.incrementAndGet();
            exchange.getResponseHeaders().set("Location", "/send?redirected=true");
            respond(exchange, 307, "redirect");
        });
        assertThrows(MessageChannelException.class, () -> client(false, true).send(
                new OutboundMessageRequest("WECHAT", "friend", "hello", "redirect-1")));
        assertEquals(1, calls.get());
    }

    private void startServer(ExchangeHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/send", exchange -> {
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
