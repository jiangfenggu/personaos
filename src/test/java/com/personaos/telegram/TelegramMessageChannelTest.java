package com.personaos.telegram;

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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TelegramMessageChannelTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsTelegramMessageThroughBotApi() throws Exception {
        AtomicReference<String> pathRef = new AtomicReference<>();
        AtomicReference<String> bodyRef = new AtomicReference<>();
        startServer(exchange -> {
            pathRef.set(exchange.getRequestURI().getPath());
            bodyRef.set(readBody(exchange));
            respond(exchange, 200, "{\"ok\":true,\"result\":{\"message_id\":1}}");
        });
        TelegramMessageChannel channel = channel();

        OutboundMessageResult result = channel.send(
                new OutboundMessageRequest("TELEGRAM", "12345", "hello", "req-tg-1"));

        assertTrue(result.success());
        assertEquals("/bottest-token/sendMessage", pathRef.get());
        assertTrue(bodyRef.get().contains("\"chat_id\":\"12345\""));
        assertTrue(bodyRef.get().contains("\"text\":\"hello\""));
    }

    @Test
    void telegramOkFalseBecomesNonRetryableFailure() throws Exception {
        startServer(exchange -> respond(exchange, 200, "{\"ok\":false,\"description\":\"chat not found\"}"));
        TelegramMessageChannel channel = channel();

        MessageChannelException error = assertThrows(MessageChannelException.class,
                () -> channel.send(new OutboundMessageRequest("TELEGRAM", "missing", "hello", "req-tg-2")));

        assertEquals(200, error.statusCode());
        assertEquals(false, error.retryable());
        assertTrue(error.getMessage().contains("chat not found"));
    }

    private TelegramMessageChannel channel() {
        PersonaProperties properties = new PersonaProperties();
        properties.getTelegram().setEnabled(true);
        properties.getTelegram().setBotToken("test-token");
        properties.getTelegram().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.getTelegram().setSendTimeoutMs(2000);
        return new TelegramMessageChannel(properties, new ObjectMapper());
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
