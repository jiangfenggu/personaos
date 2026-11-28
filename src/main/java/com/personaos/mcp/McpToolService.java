package com.personaos.mcp;

import com.personaos.security.tool.ToolAuthorization;
import com.personaos.security.tool.ToolCallAuditStore;
import com.personaos.security.tool.ToolCallRequest;
import com.personaos.security.tool.ToolGuard;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * MCP 工具调用服务——把工具调用和安全闸门绑死。
 *
 * <p>每次 {@link #callTool} 都<b>强制先过 {@link ToolGuard}</b>：
 *
 * <ul>
 *   <li>裁决 ALLOW（只读 L0/L1）→ 路由到对应 server 真正执行，并回填审计结果。
 *   <li>裁决 REQUIRE_APPROVAL（写/外部 L2/L3，含未登记工具默认 L3）→ 拦截不执行，返回"需审批"。
 *   <li>裁决 DENY（危险 L4）→ 拦截不执行，返回"已拒绝"。
 * </ul>
 *
 * <p>这就实现了系统说明的"只读先行、写操作后置"：任何非只读工具都不会在首次调用时自动执行， 而是通过 {@link ToolApprovalService}
 * 进入主人审批队列；批准后才由审批服务执行。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpToolService {

  private static final int MAX_ARGS_SUMMARY = 200;

  private final McpToolRegistry registry;
  private final ToolGuard toolGuard;
  private final ToolCallAuditStore auditStore;
  private final ToolApprovalService toolApprovalService;
  private final com.personaos.orchestration.PlanBudgetStore budgets;

  /** 发现所有可用 MCP 工具。 */
  public List<McpTool> listTools() {
    return registry.listTools();
  }

  /**
   * 经安全裁决后调用一个 MCP 工具。
   *
   * @param toolName 工具名
   * @param argumentsJson 入参 JSON
   * @param taskId 关联任务 ID，可为空
   * @param agentName 发起方 Agent，可为空
   * @return 执行结果 / 被拦截 / 错误
   */
  public McpToolResult callTool(
      String toolName, String argumentsJson, String taskId, String agentName) {
    return callTool(toolName, argumentsJson, taskId, agentName, null);
  }

  /**
   * 以稳定业务步骤标识调用工具；任务重试复用审批，不能创建第二次外部执行。
   *
   * @param toolName 工具名
   * @param argumentsJson JSON 对象参数
   * @param taskId 任务 ID
   * @param agentName Agent 名称
   * @param operationKey 任务内步骤标识；null 表示独立调用
   * @return 工具结果或原审批引用
   */
  public McpToolResult callTool(
      String toolName, String argumentsJson, String taskId, String agentName, String operationKey) {
    return callToolClaimed(
        toolName, argumentsJson, taskId, agentName, operationKey, null, null, null);
  }

  /** 生产任务传入租约，计划节点另传尝试 token；兼容入口不能伪造这些执行凭据。 */
  public McpToolResult callToolClaimed(
      String toolName,
      String argumentsJson,
      String taskId,
      String agentName,
      String operationKey,
      com.personaos.agent.TaskRunContext context,
      Long stepId,
      String attemptToken) {
    try {
      if (toolName == null || toolName.isBlank() || toolName.length() > 128) {
        return McpToolResult.error("toolName must contain 1-128 characters");
      }
      argumentsJson = McpArguments.canonical(argumentsJson);
    } catch (IllegalArgumentException e) {
      return McpToolResult.error(e.getMessage());
    }
    ToolAuthorization auth =
        toolGuard.authorize(
            new ToolCallRequest(toolName, taskId, agentName, summarize(argumentsJson)));

    if (auth.denied()) {
      auditStore.recordOutcome(auth.auditId(), "DENIED");
      return McpToolResult.blocked("denied by policy (risk=" + auth.risk() + ")");
    }
    try {
      Long existing =
          operationKey == null
              ? null
              : toolApprovalService.existingApproval(
                  taskId, agentName, operationKey, toolName, argumentsJson);
      if (existing != null) {
        auditStore.recordOutcome(auth.auditId(), "REUSED_APPROVAL_" + existing);
        return McpToolResult.pendingApproval(existing);
      }
    } catch (IllegalArgumentException e) {
      auditStore.recordOutcome(auth.auditId(), "OPERATION_CONFLICT");
      return McpToolResult.error(e.getMessage());
    }

    if (auth.needsApproval()) {
      // 写/外部工具：挂起等主人批准，不直接执行。
      Long pendingId =
          context != null
              ? toolApprovalService.requestApprovalClaimed(
                  toolName,
                  argumentsJson,
                  taskId,
                  agentName,
                  auth.risk(),
                  auth.auditId(),
                  operationKey,
                  context,
                  stepId,
                  attemptToken)
              : operationKey == null
                  ? toolApprovalService.requestApproval(
                      toolName, argumentsJson, taskId, agentName, auth.risk(), auth.auditId())
                  : toolApprovalService.requestApproval(
                      toolName,
                      argumentsJson,
                      taskId,
                      agentName,
                      auth.risk(),
                      auth.auditId(),
                      operationKey);
      auditStore.recordOutcome(auth.auditId(), "PENDING_APPROVAL");
      log.info(
          "[mcp] tool pending approval tool={} risk={} pendingId={}",
          toolName,
          auth.risk(),
          pendingId);
      return McpToolResult.pendingApproval(pendingId);
    }
    ToolLookupResult lookup = registry.lookupTool(toolName);
    if (lookup.status() == ToolLookupResult.Status.UNAVAILABLE) {
      auditStore.recordOutcome(auth.auditId(), "SERVER_UNAVAILABLE");
      return McpToolResult.error(
          "MCP server 暂不可用（发现失败: " + String.join(",", lookup.failedServers()) + "），请稍后重试");
    }
    if (lookup.status() == ToolLookupResult.Status.NOT_FOUND) {
      auditStore.recordOutcome(auth.auditId(), "NOT_FOUND");
      return McpToolResult.error("tool not found: " + toolName);
    }

    McpToolResult result =
        context != null && stepId != null
            ? lookup.transport().callTool(toolName, argumentsJson, budgets.timeout(attemptToken))
            : lookup.transport().callTool(toolName, argumentsJson);
    auditStore.recordOutcome(
        auth.auditId(), result.uncertain() ? "UNCERTAIN" : result.success() ? "SUCCESS" : "FAILED");
    return result;
  }

  private String summarize(String argumentsJson) {
    if (argumentsJson == null) {
      return null;
    }
    // Audit stores a stable digest and size; raw tool arguments may contain private messages or
    // credentials.
    return "sha256="
        + com.personaos.approval.risk.RiskReviewService.fingerprint(argumentsJson)
        + "; chars="
        + argumentsJson.length();
  }
}
