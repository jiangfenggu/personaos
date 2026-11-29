package com.personaos.mcp;

import com.personaos.config.McpProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

/**
 * MCP 工具发现、调用与审批 HTTP 接口。
 *
 * <p>MCP 未启用时返回 503。所有读取及变更端点都要求配置并匹配
 * {@code personaos.mcp.approval-token}；未配置令牌时返回 403，防止任何
 * 能访问端口的进程直接批准 L3 外部写工具。Java 服务内部直接调用 {@link McpToolService}
 * 不经过该控制器。</p>
 *
 * <p>{@code POST /api/mcp/call} 的调用仍会强制经 {@link McpToolService} → {@code ToolGuard}
 * 裁决，写/危险工具会进入人工审批或被拒绝。</p>
 */
@RestController
@RequestMapping("/api/mcp")
@RequiredArgsConstructor
public class McpController {

    public static final String APPROVAL_TOKEN_HEADER = "X-PersonaOS-Approval-Token";

    private final McpToolService mcpToolService;
    private final ToolApprovalService toolApprovalService;
    private final McpProperties mcpProperties;
    /**
     * 查询 MCP 服务状态。
     *
     * @param token 审批/管理令牌
     * @return 状态信息或鉴权失败
     */

    @GetMapping("/status")
    public ResponseEntity<?> status(@RequestHeader(value = APPROVAL_TOKEN_HEADER, required = false) String token) {
        ResponseEntity<Map<String, Object>> guard = guardMcpHttp(token);
        if (guard != null) {
            return guard;
        }
        List<ServerStatus> servers = mcpProperties.getServers().stream()
                .map(server -> new ServerStatus(
                        server.getName(),
                        server.isEnabled(),
                        StringUtils.hasText(server.getBaseUrl())
                ))
                .toList();
        return ResponseEntity.ok(Map.of(
                "enabled", mcpProperties.isEnabled(),
                "configuredServers", servers.size(),
                "discoveredTools", mcpToolService.listTools().size(),
                "servers", servers
        ));
    }
    /**
     * 列出可用 MCP 工具。
     *
     * @param token 审批/管理令牌
     * @return 工具列表或鉴权失败
     */

    @GetMapping("/tools")
    public ResponseEntity<?> tools(@RequestHeader(value = APPROVAL_TOKEN_HEADER, required = false) String token) {
        ResponseEntity<Map<String, Object>> guard = guardMcpHttp(token);
        if (guard != null) {
            return guard;
        }
        return ResponseEntity.ok(mcpToolService.listTools());
    }
    /**
     * 调用指定 MCP 工具。
     *
     * @param token 审批/管理令牌
     * @return 调用结果或鉴权失败
     */

    @PostMapping("/call")
    public ResponseEntity<?> call(@RequestHeader(value = APPROVAL_TOKEN_HEADER, required = false) String token,
                                  @RequestBody CallRequest request) {
        ResponseEntity<Map<String, Object>> guard = guardMcpMutation(token);
        if (guard != null) {
            return guard;
        }
        if (request == null || !StringUtils.hasText(request.toolName())) {
            return badRequest("toolName 不能为空");
        }
        McpToolResult result = mcpToolService.callTool(
                request.toolName(), request.arguments(), request.taskId(), request.agentName());
        return ResponseEntity.ok(result);
    }

    /** 列出待主人审批的工具调用。 */
    @GetMapping("/pending")
    public ResponseEntity<?> pending(@RequestHeader(value = APPROVAL_TOKEN_HEADER, required = false) String token) {
        ResponseEntity<Map<String, Object>> guard = guardMcpHttp(token);
        if (guard != null) {
            return guard;
        }
        return ResponseEntity.ok(toolApprovalService.listPending());
    }

    /** 主人批准并执行一个挂起的工具调用。 */
    @PostMapping("/approve")
    public ResponseEntity<?> approve(@RequestHeader(value = APPROVAL_TOKEN_HEADER, required = false) String token,
                                     @RequestBody DecisionRequest request) {
        ResponseEntity<Map<String, Object>> guard = guardMcpMutation(token);
        if (guard != null) {
            return guard;
        }
        if (request == null || request.id() == null) {
            return badRequest("id 不能为空");
        }
        return ResponseEntity.ok(toolApprovalService.approve(request.id()));
    }

    /** 主人拒绝一个挂起的工具调用。 */
    @PostMapping("/reject")
    public ResponseEntity<?> reject(@RequestHeader(value = APPROVAL_TOKEN_HEADER, required = false) String token,
                                    @RequestBody DecisionRequest request) {
        ResponseEntity<Map<String, Object>> guard = guardMcpMutation(token);
        if (guard != null) {
            return guard;
        }
        if (request == null || request.id() == null) {
            return badRequest("id 不能为空");
        }
        boolean rejected = toolApprovalService.reject(request.id());
        return ResponseEntity.ok(Map.of("rejected", rejected));
    }

    /**
     * 工具审批决策请求。
     *
     * @param id 待审批工具调用 ID
     */
    public record DecisionRequest(Long id) {
    }

    /** 返回执行中及未知结果，包含核对所需的 executionToken，必须携带审批令牌。 */
    @GetMapping("/recovery")
    public ResponseEntity<?> recovery(@RequestHeader(value = APPROVAL_TOKEN_HEADER, required = false) String token) {
        var guard = guardMcpMutation(token);
        return guard == null ? ResponseEntity.ok(toolApprovalService.listRecovery()) : guard;
    }

    /** 主人核对只记录事实；NOT_EXECUTED 重新开放审批，但不立即重新执行。 */
    @PostMapping("/reconcile")
    public ResponseEntity<?> reconcile(@RequestHeader(value = APPROVAL_TOKEN_HEADER, required = false) String token,
                                       @RequestBody ReconcileRequest request) {
        var guard = guardMcpMutation(token);
        if (guard != null) return guard;
        if (request == null || request.id() == null) return badRequest("id is required");
        try {
            boolean changed = toolApprovalService.reconcile(request.id(), request.executionToken(),
                    request.resolution(), request.resultContent(), request.note());
            return changed ? ResponseEntity.ok(Map.of("reconciled", true))
                    : ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", "MCP_ATTEMPT_CHANGED"));
        } catch (IllegalArgumentException e) {
            return badRequest(e.getMessage());
        }
    }

    /** 核对请求必须绑定看到的执行尝试，note 保存主人的核对依据。 */
    public record ReconcileRequest(Long id, String executionToken, String resolution, String resultContent, String note) { }

    /**
     * MCP server 配置状态视图。
     *
     * @param name server 名称
     * @param enabled 是否启用
     * @param baseUrlConfigured 是否配置了 JSON-RPC HTTP 地址
     */
    public record ServerStatus(String name, boolean enabled, boolean baseUrlConfigured) {
    }
    /**
     * 执行门禁校验（McpHttp）。
     *
     * @param token 参数
     * @return 返回值
     */

    private ResponseEntity<Map<String, Object>> guardMcpHttp(String token) {
        return guardMcpMutation(token);
    }

    /**
     * 变更端点门禁：call/approve/reject 必须在令牌已配置的前提下匹配。
     *
     * <p>与只读门禁共用 fail-closed 契约——令牌未配置时拒绝，
     * 否则任何能访问该端口的进程都能批准外部写工具。</p>
     *
     * @param token 请求携带的令牌
     * @return null 表示放行；否则为拒绝响应
     */
    private ResponseEntity<Map<String, Object>> guardMcpMutation(String token) {
        if (!mcpProperties.isEnabled()) {
            return disabled();
        }
        if (com.personaos.security.ConsoleSessionService.requestAuthorized(true)) return null;
        if (!StringUtils.hasText(mcpProperties.getApprovalToken())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "code", "MCP_APPROVAL_TOKEN_REQUIRED",
                    "message", "MCP 管理接口要求先配置 personaos.mcp.approval-token"
            ));
        }
        if (!constantTimeEquals(mcpProperties.getApprovalToken(), token)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "code", "MCP_APPROVAL_TOKEN_INVALID",
                    "message", "MCP HTTP 管理令牌无效"
            ));
        }
        return null;
    }
    /**
     * 返回禁用态响应。
     *
     * @return 返回值
     */

    private ResponseEntity<Map<String, Object>> disabled() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                "code", "MCP_DISABLED",
                "message", "MCP 未启用。配置 personaos.mcp.enabled=true 并添加 servers"
        ));
    }
    /**
     * 执行内部方法 badRequest。
     *
     * @param message 参数
     * @return 返回值
     */

    private ResponseEntity<Map<String, Object>> badRequest(String message) {
        return ResponseEntity.badRequest().body(Map.of(
                "code", "MCP_BAD_REQUEST",
                "message", message
        ));
    }
    /**
     * 执行内部方法 constantTimeEquals。
     *
     * @param expected 参数
     * @param actual 参数
     * @return 返回值
     */

    private boolean constantTimeEquals(String expected, String actual) {
        if (actual == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8)
        );
    }

    /**
     * 工具调用请求。
     *
     * @param toolName 工具名
     * @param arguments 工具参数 JSON
     * @param taskId 关联任务 ID，可为空
     * @param agentName 发起方 Agent 名称，可为空
     */
    public record CallRequest(String toolName, String arguments, String taskId, String agentName) {
    }
}
