package com.personaos.mcp;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class StreamableHttpMcpTransportTest {
  @Test
  void boundedCallStopsSlowInitializationBeforeAnyToolDispatch() throws Exception {
    AtomicInteger toolCalls = new AtomicInteger();
    var json = new ObjectMapper();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/mcp",
        exchange -> {
          var request = json.readTree(exchange.getRequestBody());
          if ("tools/call".equals(request.path("method").asText())) toolCalls.incrementAndGet();
          try {
            Thread.sleep(500);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          exchange.close();
        });
    server.start();
    try {
      var transport =
          new StreamableHttpMcpTransport(
              "slow",
              "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp",
              json,
              Map.of(),
              "2025-03-26");
      long start = System.nanoTime();
      var result = transport.callTool("write", "{}", 50);
      assertFalse(result.success());
      assertTrue((System.nanoTime() - start) / 1_000_000 < 1000);
      assertEquals(0, toolCalls.get());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void initializesSessionFollowsCursorAndReadsMatchingSseResultWithoutReplayingCall()
      throws Exception {
    ObjectMapper json = new ObjectMapper();
    AtomicInteger calls = new AtomicInteger(),
        pages = new AtomicInteger(),
        initialized = new AtomicInteger();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/mcp",
        exchange -> {
          var body = json.readTree(exchange.getRequestBody());
          String method = body.path("method").asText();
          if (method.equals("initialize")) {
            initialized.incrementAndGet();
            exchange.getResponseHeaders().set("Mcp-Session-Id", "session-one");
          } else
            assertEquals("session-one", exchange.getRequestHeaders().getFirst("Mcp-Session-Id"));
          if (method.equals("notifications/initialized")) {
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
            return;
          }
          String result;
          if (method.equals("initialize"))
            result = "{\"protocolVersion\":\"2025-03-26\",\"capabilities\":{}}";
          else if (method.equals("tools/list")) {
            int page = pages.incrementAndGet();
            result =
                page == 1
                    ? "{\"tools\":[],\"nextCursor\":\"page2\"}"
                    : "{\"tools\":[{\"name\":\"demo\",\"inputSchema\":{\"type\":\"object\"}}]}";
          } else {
            calls.incrementAndGet();
            result = "{\"content\":[{\"type\":\"text\",\"text\":\"done\"}]}";
          }
          String response =
              "{\"jsonrpc\":\"2.0\",\"id\":"
                  + body.path("id").asLong()
                  + ",\"result\":"
                  + result
                  + "}";
          if (method.equals("tools/call")) {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            response =
                "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\ndata: "
                    + response
                    + "\n\n";
          } else exchange.getResponseHeaders().set("Content-Type", "application/json");
          byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
    try {
      var transport =
          new StreamableHttpMcpTransport(
              "test",
              "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp",
              json,
              Map.of(),
              "2025-03-26");
      assertEquals(1, transport.listTools().size());
      assertEquals(2, pages.get());
      assertEquals("done", transport.callTool("demo", "{}").content());
      assertEquals(1, initialized.get());
      assertEquals(1, calls.get());
    } finally {
      server.stop(0);
    }
  }
}
