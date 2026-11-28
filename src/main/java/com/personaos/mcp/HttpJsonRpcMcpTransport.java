package com.personaos.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.util.StringUtils;

/**
 * JSON-RPC 2.0 over HTTP 的 MCP 传输实现。
 *
 * <p>对 MCP Server 端点 POST {@code tools/list} / {@code tools/call} 请求并解析标准 MCP 响应 （{@code
 * result.tools[]} / {@code result.content[].text}）。
 *
 * <p>该类已有本地 JSON-RPC 协议级测试，覆盖 {@code tools/list} 和 {@code tools/call}
 * 的请求/响应解析。当前项目优先支持“本机自用、无登录鉴权”的 MCP Server，因此这里不再追加 Authorization 请求头；如果以后接入远端共享 server，再单独通过 ADR
 * 设计 server 级认证。
 *
 * <p>本类不是 Spring bean，由 {@link McpTransportProvider} 按配置创建。
 */
@Slf4j
public class HttpJsonRpcMcpTransport implements McpTransport {

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private final String serverName;
  private final String baseUrl;
  private final ObjectMapper objectMapper;
  private final OkHttpClient client;
  private final AtomicLong requestIds = new AtomicLong();
  private static final long MAX_RESPONSE_BYTES = 1024 * 1024;

  /**
   * 构造 HTTP JSON-RPC MCP 传输层。
   *
   * @param serverName 服务端逻辑名
   * @param baseUrl MCP 服务 base URL
   * @param objectMapper JSON 序列化
   */
  public HttpJsonRpcMcpTransport(String serverName, String baseUrl, ObjectMapper objectMapper) {
    this.serverName = serverName;
    this.baseUrl = baseUrl;
    this.objectMapper = objectMapper;
    this.client =
        new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            // MCP tools/call 可能产生外部副作用，不允许 HTTP 层隐式重试或重定向。
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build();
  }

  /** 配置入口注入受出口策略保护的客户端；旧构造器保留协议隔离测试。 */
  public HttpJsonRpcMcpTransport(
      String serverName,
      String baseUrl,
      ObjectMapper objectMapper,
      OkHttpClient client,
      java.util.Map<String, String> headers) {
    this.serverName = serverName;
    this.baseUrl = baseUrl;
    this.objectMapper = objectMapper;
    this.client =
        client
            .newBuilder()
            .connectionPool(new okhttp3.ConnectionPool(0, 1, TimeUnit.SECONDS))
            .build();
    this.headers = java.util.Map.copyOf(headers);
  }

  private java.util.Map<String, String> headers = java.util.Map.of();

  /**
   * 返回服务端名称。
   *
   * @return 名称
   */
  @Override
  public String serverName() {
    return serverName;
  }

  /**
   * 传输是否可用（配置与连通性层面）。
   *
   * @return 可用返回 {@code true}
   */
  @Override
  public boolean enabled() {
    return StringUtils.hasText(baseUrl);
  }

  /**
   * 列出远端 MCP 工具。
   *
   * @return 工具描述列表
   */
  @Override
  public List<McpTool> listTools() {
    JsonNode result = rpc("tools/list", objectMapper.createObjectNode());
    List<McpTool> tools = new ArrayList<>();
    JsonNode array = result.path("tools");
    if (!array.isArray()) {
      throw new IllegalStateException("MCP tools/list returned invalid tools array");
    }
    if (array.isArray()) {
      for (JsonNode node : array) {
        tools.add(
            new McpTool(
                node.path("name").asText(""),
                node.path("description").asText(""),
                serverName,
                node.path("inputSchema").toString()));
      }
    }
    return tools;
  }

  /**
   * 调用指定 MCP 工具。
   *
   * @param toolName 工具名
   * @param argumentsJson JSON 参数
   * @return 调用结果
   */
  @Override
  public McpToolResult callTool(String toolName, String argumentsJson) {
    return callToolInternal(toolName, argumentsJson, 45000);
  }

  @Override
  public McpToolResult callTool(String toolName, String argumentsJson, long timeoutMs) {
    if (timeoutMs <= 0) return McpToolResult.error("plan budget exhausted before dispatch");
    return callToolInternal(toolName, argumentsJson, Math.min(45000, timeoutMs));
  }

  private McpToolResult callToolInternal(String toolName, String argumentsJson, long timeoutMs) {
    String canonical;
    try {
      canonical = McpArguments.canonical(argumentsJson);
    } catch (IllegalArgumentException e) {
      return McpToolResult.error(e.getMessage());
    }
    try {
      ObjectNode params = objectMapper.createObjectNode();
      params.put("name", toolName);
      JsonNode arguments = objectMapper.readTree(canonical);
      params.set("arguments", arguments);

      JsonNode result = rpc("tools/call", params, timeoutMs);
      if ((!result.path("content").isArray() && !result.path("structuredContent").isObject())
          || (result.has("isError") && !result.get("isError").isBoolean())) {
        return McpToolResult.uncertain("MCP RPC tools/call failed: invalid tool result");
      }
      boolean isError = result.path("isError").asBoolean(false);
      return new McpToolResult(
          !isError, false, extractText(result), isError ? "tool reported error" : null, null);
    } catch (RejectedRpc e) {
      return McpToolResult.error(e.getMessage());
    } catch (Exception e) {
      // 不把远端响应体或异常 cause 写进日志，避免工具回显凭据造成泄露。
      log.warn(
          "[mcp:{}] tool outcome unknown tool={} failureType={}",
          serverName,
          toolName,
          e.getClass().getSimpleName());
      return McpToolResult.uncertain("MCP RPC tools/call failed: response unavailable or invalid");
    }
  }

  private JsonNode rpc(String method, JsonNode params) {
    return rpc(method, params, 45000);
  }

  private JsonNode rpc(String method, JsonNode params, long timeoutMs) {
    try {
      ObjectNode body = objectMapper.createObjectNode();
      body.put("jsonrpc", "2.0");
      long requestId = requestIds.incrementAndGet();
      body.put("id", requestId);
      body.put("method", method);
      body.set("params", params);

      Request.Builder builder =
          new Request.Builder()
              .url(baseUrl)
              .post(RequestBody.create(objectMapper.writeValueAsString(body), JSON));
      headers.forEach(builder::header);
      Request request = builder.build();
      try (Response response =
          client
              .newBuilder()
              .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
              .build()
              .newCall(request)
              .execute()) {
        byte[] bytes =
            response.body() == null
                ? new byte[0]
                : response.body().byteStream().readNBytes((int) MAX_RESPONSE_BYTES + 1);
        if (bytes.length > MAX_RESPONSE_BYTES) {
          throw new IllegalStateException("MCP response exceeds size limit");
        }
        if (!response.isSuccessful()) {
          throw new IllegalStateException("MCP server status " + response.code());
        }
        JsonNode root = objectMapper.readTree(bytes);
        if (root == null
            || !root.isObject()
            || !"2.0".equals(root.path("jsonrpc").asText())
            || !root.path("id").isIntegralNumber()
            || root.path("id").asLong() != requestId) {
          throw new IllegalStateException("MCP response envelope does not match request");
        }
        if (root.has("error") && !root.path("error").isNull()) {
          if (root.has("result") || !root.path("error").path("code").isIntegralNumber()) {
            throw new IllegalStateException("MCP malformed error response");
          }
          throw new RejectedRpc(
              "MCP RPC "
                  + method
                  + " failed: server error code="
                  + root.path("error").path("code").asInt());
        }
        if (!root.path("result").isObject()) throw new IllegalStateException("MCP missing result");
        return root.path("result");
      }
    } catch (RejectedRpc e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("MCP RPC " + method + " failed");
    }
  }

  /** 合法 JSON-RPC 错误是服务端明确拒绝，与网络结果未知分开。 */
  private static final class RejectedRpc extends RuntimeException {
    private RejectedRpc(String message) {
      super(message);
    }
  }

  /**
   * 提取信息（Text）。
   *
   * @param result 参数
   * @return 返回值
   */
  private String extractText(JsonNode result) {
    JsonNode content = result.path("content");
    if (content.isArray()) {
      StringBuilder builder = new StringBuilder();
      for (JsonNode item : content) {
        if (builder.length() > 0) {
          builder.append("\n");
        }
        builder.append(item.path("text").asText(""));
      }
      return builder.toString();
    }
    return result.toString();
  }
}
