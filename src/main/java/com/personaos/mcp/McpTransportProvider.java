package com.personaos.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.config.McpProperties;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 按配置创建并缓存 MCP 传输。
 *
 * <p>MCP 未启用时返回空列表（注册表与调用服务因此自然变成"无工具"）。启用后为每个有效 server 建一个 {@link
 * HttpJsonRpcMcpTransport}，懒加载并缓存。当前只读取 server 名称和 HTTP 地址， 不在传输层追加登录或 token 头，保持本机自用场景的最小配置。
 */
@Service
@RequiredArgsConstructor
public class McpTransportProvider {

  private final McpProperties mcpProperties;
  private final ObjectMapper objectMapper;
  private final com.personaos.security.OutboundHttp network;

  private volatile List<McpTransport> cached;

  /** 当前可用的传输列表。 */
  public List<McpTransport> active() {
    if (!mcpProperties.isEnabled()) {
      return List.of();
    }
    if (cached == null) {
      synchronized (this) {
        if (cached == null) {
          List<McpTransport> transports = new ArrayList<>();
          for (McpProperties.Server server : mcpProperties.getServers()) {
            if (server.isEnabled() && StringUtils.hasText(server.getBaseUrl())) {
              if ("streamable-http".equals(server.getTransport())) {
                transports.add(
                    new StreamableHttpMcpTransport(
                        serverName(server),
                        server.getBaseUrl(),
                        objectMapper,
                        server.getHeaders(),
                        server.getProtocolVersion(),
                        client()));
                continue;
              }
              if (!"direct-json-rpc".equals(server.getTransport()))
                throw new IllegalArgumentException("Unsupported MCP transport");
              transports.add(
                  new HttpJsonRpcMcpTransport(
                      serverName(server),
                      server.getBaseUrl(),
                      objectMapper,
                      client(),
                      server.getHeaders()));
            }
          }
          cached = transports;
        }
      }
    }
    return cached;
  }

  private String serverName(McpProperties.Server server) {
    return StringUtils.hasText(server.getName()) ? server.getName().trim() : "mcp";
  }

  private okhttp3.OkHttpClient client() {
    return network
        .harden(
            new okhttp3.OkHttpClient.Builder()
                .connectTimeout(java.time.Duration.ofSeconds(10))
                .readTimeout(java.time.Duration.ofSeconds(30))
                .callTimeout(java.time.Duration.ofSeconds(45)))
        .build();
  }
}
