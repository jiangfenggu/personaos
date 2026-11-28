package com.personaos.mcp;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import okhttp3.*;

/**
 * MCP Streamable HTTP（2025-03-26）。初始化和会话令牌属于传输状态，不是业务执行状态。 POST 可返回 JSON 或 SSE；遇到断线/会话丢失不重放
 * tools/call，交由业务层记录 UNCERTAIN。 工具列表游标最多翻 100 页，响应最多 1 MiB，防止错误服务端无限占用线程和内存。
 */
@lombok.extern.slf4j.Slf4j
public class StreamableHttpMcpTransport implements McpTransport {
  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
  private final String name, url, protocol;
  private final ObjectMapper json;
  private final Map<String, String> headers;
  private final OkHttpClient client;
  private final AtomicLong ids = new AtomicLong();
  private volatile String session;
  private volatile boolean initialized;
  private final java.util.concurrent.locks.ReentrantLock initialization =
      new java.util.concurrent.locks.ReentrantLock();

  public StreamableHttpMcpTransport(
      String name, String url, ObjectMapper json, Map<String, String> headers, String protocol) {
    this(
        name,
        url,
        json,
        headers,
        protocol,
        new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build());
  }

  public StreamableHttpMcpTransport(
      String name,
      String url,
      ObjectMapper json,
      Map<String, String> headers,
      String protocol,
      OkHttpClient client) {
    this.name = name;
    this.url = url;
    this.json = json;
    this.headers = Map.copyOf(headers);
    this.protocol = protocol;
    // 工具外发禁止透明重试；同时不复用可能被服务端空闲关闭的连接，避免“第一次批准碰到旧 socket”。
    this.client =
        client.newBuilder().connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS)).build();
  }

  public String serverName() {
    return name;
  }

  public boolean enabled() {
    return url != null && !url.isBlank();
  }

  private void initialize() {
    initialize(45000);
  }

  private void initialize(long timeoutMs) {
    if (initialized) return;
    long start = System.nanoTime();
    boolean locked = false;
    try {
      locked = initialization.tryLock(timeoutMs, TimeUnit.MILLISECONDS);
      if (!locked) throw new IllegalStateException("MCP initialization deadline exceeded");
      if (initialized) return;
      session = null;
      var params = json.createObjectNode().put("protocolVersion", protocol);
      params.set("capabilities", json.createObjectNode());
      params.set(
          "clientInfo", json.createObjectNode().put("name", "PersonaOS").put("version", "0.1"));
      var result = exchange("initialize", params, false, remaining(timeoutMs, start));
      if (!protocol.equals(result.path("protocolVersion").asText()))
        throw new IllegalStateException("Unsupported MCP protocol version");
      exchange(
          "notifications/initialized", json.createObjectNode(), true, remaining(timeoutMs, start));
      initialized = true;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("MCP initialization interrupted");
    } finally {
      if (locked) initialization.unlock();
    }
  }

  private static long remaining(long timeoutMs, long start) {
    long left = timeoutMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    if (left <= 0) throw new IllegalStateException("MCP deadline exceeded");
    return left;
  }

  public List<McpTool> listTools() {
    initialize();
    List<McpTool> tools = new ArrayList<>();
    Set<String> cursors = new HashSet<>();
    String cursor = null;
    for (int page = 0; page < 100; page++) {
      var params = json.createObjectNode();
      if (cursor != null) params.put("cursor", cursor);
      var result = exchange("tools/list", params, false);
      if (!result.path("tools").isArray())
        throw new IllegalStateException("Invalid MCP tools list");
      for (var tool : result.path("tools"))
        tools.add(
            new McpTool(
                tool.path("name").asText(),
                tool.path("description").asText(),
                name,
                tool.path("inputSchema").toString()));
      cursor = result.path("nextCursor").asText(null);
      if (cursor == null || cursor.isBlank()) return tools;
      if (!cursors.add(cursor)) throw new IllegalStateException("Repeated MCP discovery cursor");
    }
    throw new IllegalStateException("MCP discovery page limit reached");
  }

  public McpToolResult callTool(String toolName, String arguments) {
    return callToolInternal(toolName, arguments, 45000);
  }

  @Override
  public McpToolResult callTool(String toolName, String arguments, long timeoutMs) {
    if (timeoutMs <= 0) return McpToolResult.error("plan budget exhausted before dispatch");
    return callToolInternal(toolName, arguments, Math.min(45000, timeoutMs));
  }

  private McpToolResult callToolInternal(String toolName, String arguments, long timeoutMs) {
    try {
      String canonical = McpArguments.canonical(arguments);
      long start = System.nanoTime();
      initialize(timeoutMs);
      long remaining = timeoutMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
      if (remaining <= 0) return McpToolResult.error("plan budget exhausted before tool dispatch");
      var params = json.createObjectNode().put("name", toolName);
      params.set("arguments", json.readTree(canonical));
      var result = exchange("tools/call", params, false, remaining);
      if (!result.path("content").isArray())
        return McpToolResult.uncertain("Invalid MCP tool result");
      StringJoiner text = new StringJoiner("\n");
      for (var item : result.path("content"))
        if ("text".equals(item.path("type").asText())) text.add(item.path("text").asText());
      return result.path("isError").asBoolean(false)
          ? McpToolResult.error(text.toString())
          : McpToolResult.ok(text.toString());
    } catch (RejectedRpc e) {
      return McpToolResult.error(e.getMessage());
    } catch (IllegalArgumentException e) {
      return McpToolResult.error("Invalid MCP arguments");
    } catch (Exception e) {
      Throwable cause = e;
      while (cause.getCause() != null) cause = cause.getCause();
      log.warn(
          "[mcp] streamable call outcome unknown server={} failureType={}",
          name,
          cause.getClass().getName());
      return McpToolResult.uncertain("MCP result unavailable; execution was not retried");
    }
  }

  private JsonNode exchange(String method, ObjectNode params, boolean notification) {
    return exchange(method, params, notification, 45000);
  }

  private JsonNode exchange(
      String method, ObjectNode params, boolean notification, long timeoutMs) {
    long id = ids.incrementAndGet();
    var body = json.createObjectNode().put("jsonrpc", "2.0").put("method", method);
    if (!notification) body.put("id", id);
    body.set("params", params);
    var request =
        new Request.Builder()
            .url(url)
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", protocol);
    headers.forEach(request::header);
    if (session != null) request.header("Mcp-Session-Id", session);
    try (Response response =
        client
            .newBuilder()
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
            .newCall(request.post(RequestBody.create(json.writeValueAsString(body), JSON)).build())
            .execute()) {
      if (response.code() == 404) {
        initialized = false;
        session = null;
        throw new IOException("MCP session expired");
      }
      if (!response.isSuccessful()) throw new IOException("MCP HTTP status " + response.code());
      if (response.header("Mcp-Session-Id") != null && method.equals("initialize"))
        session = response.header("Mcp-Session-Id");
      if (notification) return json.createObjectNode();
      if (response.body() == null) throw new IOException("Missing response");
      JsonNode root;
      if (response
          .header("Content-Type", "")
          .toLowerCase(Locale.ROOT)
          .startsWith("text/event-stream")) {
        var reader =
            new BufferedReader(
                new InputStreamReader(response.body().byteStream(), StandardCharsets.UTF_8));
        StringBuilder event = new StringBuilder();
        int total = 0;
        String line;
        root = null;
        while ((line = reader.readLine()) != null) {
          total += line.getBytes(StandardCharsets.UTF_8).length + 1;
          if (total > 1048576) throw new IOException("SSE response too large");
          if (line.isEmpty()) {
            if (!event.isEmpty()) {
              var candidate = json.readTree(event.toString());
              event.setLength(0);
              if (candidate != null
                  && candidate.path("id").isIntegralNumber()
                  && candidate.path("id").asLong() == id) {
                root = candidate;
                break;
              }
            }
          } else if (line.startsWith("data:")) {
            if (!event.isEmpty()) event.append('\n');
            event.append(line.substring(5).stripLeading());
          }
        }
        if (root == null) throw new IOException("SSE closed without matching response");
      } else {
        byte[] bytes = response.body().byteStream().readNBytes(1048577);
        if (bytes.length > 1048576) throw new IOException("Response too large");
        root = json.readTree(bytes);
      }
      if (root == null
          || !"2.0".equals(root.path("jsonrpc").asText())
          || !root.path("id").isIntegralNumber()
          || root.path("id").asLong() != id) throw new IOException("MCP response ID mismatch");
      if (root.has("error")) {
        if (root.has("result") || !root.path("error").path("code").isIntegralNumber())
          throw new IOException("Malformed RPC error");
        throw new RejectedRpc(
            "MCP rejected request (code=" + root.path("error").path("code").asInt() + ")");
      }
      if (!root.path("result").isObject()) throw new IOException("Missing RPC result");
      return root.get("result");
    } catch (RejectedRpc e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("MCP transport failed", e);
    }
  }

  private static class RejectedRpc extends RuntimeException {
    RejectedRpc(String message) {
      super(message);
    }
  }
}
