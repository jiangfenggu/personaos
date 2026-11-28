package com.personaos.config;

import java.util.ArrayList;
import java.util.List;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * MCP（Model Context Protocol）客户端配置。默认<b>关闭</b>。
 *
 * <p>启用后，客户端会向配置的每个 MCP Server 发起 {@code tools/list} 发现工具、用 {@code tools/call} 调用。所有调用<b>强制经过
 * {@link com.personaos.security.tool.ToolGuard}</b> 裁决：只读工具（在 {@code personaos.tool.risk-overrides}
 * 中登记为 L0/L1）放行执行，写/危险 工具被拦截（需审批/拒绝）。即"只读先行，写操作后置"。
 *
 * <pre>
 * personaos.mcp:
 *   enabled: true
 *   servers:
 *     - name: docs
 *       base-url: http://localhost:9000/mcp
 *       enabled: true
 * </pre>
 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.mcp")
public class McpProperties {

  /** 是否启用 MCP 客户端。默认关闭。 */
  private boolean enabled = false;

  /**
   * MCP HTTP 管理接口令牌。
   *
   * <p>读取与修改端点均要求独立审批令牌； <b>变更端点（call/approve/reject）要求本令牌已配置</b>，留空时一律 403。 设置后请求需携带 {@code
   * X-PersonaOS-Approval-Token}。
   */
  private String approvalToken = "";

  /**
   * 工具发现快照的缓存时长（秒）。默认 60 秒。
   *
   * <p>过期后下一次查找会重新对各 server 执行 {@code tools/list}；期间命中快照的 调用不产生远端 HTTP 往返。设为 0 表示每次都实时发现（恢复旧行为）。
   */
  private long discoveryCacheTtlSeconds = 60;

  /** 准备/执行尝试的租期；必须大于 HTTP callTimeout（45 秒），最小按 60 秒执行。 */
  private long executionTimeoutSeconds = 120;

  /** 已配置的 MCP Server 列表。 */
  private List<Server> servers = new ArrayList<>();

  @Data
  public static class Server {
    /** direct-json-rpc 兼容原服务；streamable-http 执行初始化与会话协商。 */
    private String transport = "direct-json-rpc";

    private String protocolVersion = "2025-03-26";

    /** 只通过环境变量注入凭据，配置与日志中不输出这些值。 */
    private java.util.Map<String, String> headers = new java.util.HashMap<>();

    /** server 标识名。 */
    private String name;

    /** JSON-RPC over HTTP 的端点 URL。 */
    private String baseUrl;

    /** 是否启用该 server。 */
    private boolean enabled = true;
  }
}
