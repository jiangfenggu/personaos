package com.personaos.mcp;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.channel.MessageDeliveryService;
import com.personaos.config.McpProperties;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.security.RiskLevel;
import com.personaos.security.tool.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 工具审批与执行恢复服务。
 *
 * <p>先在 PREPARING 中复验策略、发现工具，再持久化 EXECUTING 后外发。 网络故障或执行进程中断进入 UNCERTAIN，只接受主人核对，不自动重复外部副作用。
 * 数据库更新通过 ToolApprovalStore 事务化提交，网络调用不持有数据库事务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolApprovalService {
  private final PendingToolCallMapper mapper;
  private final McpToolRegistry registry;
  private final MessageDeliveryService messageDeliveryService;
  private final OwnerIdentityService ownerIdentityService;
  private final ToolCallAuditStore auditStore;
  private final ApplicationEventPublisher eventPublisher;
  private final ToolRiskPolicy toolRiskPolicy;
  private final ApprovalPolicy approvalPolicy;
  private final ToolApprovalStore store;
  private final McpProperties properties;

  /** 无稳定步骤标识的兼容入口；每次调用创建独立审批。 */
  public Long requestApproval(
      String toolName,
      String argumentsJson,
      String taskId,
      String agentName,
      RiskLevel risk,
      Long auditId) {
    return requestApproval(toolName, argumentsJson, taskId, agentName, risk, auditId, null);
  }

  /**
   * 创建或复用业务步骤审批，同一标识不允许改变工具及参数。
   *
   * @param toolName 工具名
   * @param argumentsJson JSON 对象参数
   * @param taskId 所属任务
   * @param agentName 发起 Agent
   * @param risk 风险级别
   * @param auditId 原始裁决审计 ID
   * @param operationKey 任务内稳定步骤名，null 表示独立调用
   * @return 新建或复用的审批 ID
   */
  public Long requestApproval(
      String toolName,
      String argumentsJson,
      String taskId,
      String agentName,
      RiskLevel risk,
      Long auditId,
      String operationKey) {
    return requestApprovalClaimed(
        toolName, argumentsJson, taskId, agentName, risk, auditId, operationKey, null, null, null);
  }

  public Long requestApprovalClaimed(
      String toolName,
      String argumentsJson,
      String taskId,
      String agentName,
      RiskLevel risk,
      Long auditId,
      String operationKey,
      com.personaos.agent.TaskRunContext context,
      Long stepId,
      String attemptToken) {
    if (operationKey != null
        && (!StringUtils.hasText(taskId)
            || !StringUtils.hasText(agentName)
            || operationKey.isBlank()
            || operationKey.length() > 128)) {
      throw new IllegalArgumentException(
          "Stable MCP operation requires taskId, agentName and a 1-128 character key");
    }
    String key = operationKey == null ? UUID.randomUUID().toString() : operationKey;
    PendingToolCall candidate =
        PendingToolCall.builder()
            .toolName(toolName)
            .argumentsJson(McpArguments.canonical(argumentsJson))
            .taskId(taskId)
            .agentName(agentName)
            .risk(risk == null ? null : risk.name())
            .auditId(auditId)
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .requestKey(McpArguments.requestKey(taskId, agentName, key))
            .build();
    ToolApprovalStore.Requested requested =
        context == null
            ? store.request(candidate)
            : store.requestClaimed(candidate, context, stepId, attemptToken);
    if (requested.created()) notifyOwner(requested.pending());
    return requested.pending().getId();
  }

  /**
   * 查找已存在的步骤审批，即使风险配置后来降低，也不能重新执行同一步外部动作。
   *
   * @return 已有审批 ID；尚未创建时为 null
   */
  public Long existingApproval(
      String taskId, String agentName, String operationKey, String toolName, String arguments) {
    if (operationKey == null) return null;
    PendingToolCall existing =
        mapper.findByRequestKey(McpArguments.requestKey(taskId, agentName, operationKey));
    if (existing == null) return null;
    if (!java.util.Objects.equals(existing.getToolName(), toolName)
        || !java.util.Objects.equals(existing.getArgumentsJson(), arguments)) {
      throw new IllegalArgumentException(
          "MCP operation key already belongs to different tool arguments");
    }
    return existing.getId();
  }

  /**
   * 主人批准一次工具执行。重复批准返回已有状态，不再次外发。
   *
   * @param id 待审批 ID
   * @return 执行结果或等待/待核对状态
   */
  public McpToolResult approve(Long id) {
    PendingToolCall pending = mapper.selectById(id);
    if (pending == null || !"PENDING".equals(pending.getStatus())) return stateResult(pending);
    String token = UUID.randomUUID().toString();
    if (!store.reserve(id, token, deadline())) return stateResult(mapper.selectById(id));
    pending.setExecutionToken(token);
    ToolLookupResult lookup;
    try {
      if (approvalPolicy.decide(toolRiskPolicy.riskOf(pending.getToolName()))
          == ToolDecision.DENY) {
        return finish(
            pending,
            "PREPARING",
            "FAILED",
            McpToolResult.blocked("denied by policy at approval time"));
      }
      lookup = registry.lookupTool(pending.getToolName());
      if (lookup.status() == ToolLookupResult.Status.UNAVAILABLE) {
        store.settle(
            id, token, "PREPARING", "PENDING", null, "tool discovery unavailable; no dispatch");
        return McpToolResult.error("MCP server unavailable; approve may be retried");
      }
      if (lookup.status() == ToolLookupResult.Status.NOT_FOUND) {
        return finish(pending, "PREPARING", "FAILED", McpToolResult.error("tool not found"));
      }
    } catch (Exception e) {
      // 还没有跨过外发边界，准备阶段异常允许重新审批。
      store.settle(id, token, "PREPARING", "PENDING", null, "preparation failed; no dispatch");
      log.warn("[tool-approval] preparation failed id={}", id, e);
      return McpToolResult.error("MCP preparation failed; approve may be retried");
    }
    if (!store.begin(id, token, deadline())) return stateResult(mapper.selectById(id));
    McpToolResult result;
    try {
      result =
          pending.getPlanStepId() == null
              ? lookup.transport().callTool(pending.getToolName(), pending.getArgumentsJson())
              : lookup
                  .transport()
                  .callTool(
                      pending.getToolName(),
                      pending.getArgumentsJson(),
                      store.executionTimeout(id, token));
      if (result == null) result = McpToolResult.uncertain("transport returned no outcome");
    } catch (Exception e) {
      // 已标记 EXECUTING，异常不能证明没有副作用。
      log.warn("[tool-approval] dispatch outcome unknown id={}", id, e);
      result = McpToolResult.uncertain("transport interrupted; owner reconciliation required");
    }
    return finish(
        pending,
        "EXECUTING",
        result.uncertain() ? "UNCERTAIN" : result.success() ? "EXECUTED" : "FAILED",
        result);
  }

  /** 提交结果失败也不能让调用方误认为可安全重试，后台会回收 EXECUTING。 */
  private McpToolResult finish(
      PendingToolCall pending, String expected, String status, McpToolResult result) {
    String content = result.content() != null ? result.content() : result.error();
    try {
      if (!store.settle(
          pending.getId(),
          pending.getExecutionToken(),
          expected,
          status,
          content,
          "tool outcome: " + status)) {
        return McpToolResult.uncertain(
            "attempt expired or changed; inspect approval " + pending.getId());
      }
    } catch (Exception e) {
      log.warn("[tool-approval] cannot persist result id={}", pending.getId(), e);
      return McpToolResult.uncertain(
          "outcome persistence failed; inspect approval " + pending.getId());
    }
    if ("UNCERTAIN".equals(status)) {
      pending.setStatus(status);
      notifyOwner(pending);
    } else {
      publishStoredDecision(pending.getId());
    }
    return result;
  }

  /** 拒绝仅适用于 PENDING，不能撤回已经发出的操作。 */
  public boolean reject(Long id) {
    PendingToolCall pending = mapper.selectById(id);
    if (pending == null || !"PENDING".equals(pending.getStatus())) return false;
    boolean changed =
        store.settle(
            id, pending.getExecutionToken(), "PENDING", "REJECTED", null, "rejected by owner");
    if (changed) publishStoredDecision(id);
    return changed;
  }

  /**
   * 主人核对未知结果，只记录结论，不执行工具。
   *
   * @param id 审批 ID
   * @param executionToken 列表中本次尝试标识，防止过期页面覆盖新尝试
   * @param resolution EXECUTED、FAILED 或 NOT_EXECUTED；后者重新开放审批
   * @param result 核实成功时的结果，例如视频/发布地址
   * @param note 主人的核对依据，不能为空
   * @return 状态转换成功为 true，记录已改变为 false
   */
  public boolean reconcile(
      Long id, String executionToken, String resolution, String result, String note) {
    if (!StringUtils.hasText(executionToken)
        || !StringUtils.hasText(note)
        || note.length() > 2000
        || !Set.of("EXECUTED", "FAILED", "NOT_EXECUTED")
            .contains(resolution == null ? "" : resolution)
        || ("EXECUTED".equals(resolution) && !StringUtils.hasText(result))
        || (result != null && result.length() > 65536)) {
      throw new IllegalArgumentException(
          "Reconciliation requires token, resolution, note and successful result (max 64 KiB)");
    }
    String target = "NOT_EXECUTED".equals(resolution) ? "PENDING" : resolution;
    boolean changed =
        store.settle(
            id, executionToken, "UNCERTAIN", target, result, "owner reconciliation: " + note);
    if (changed && !"PENDING".equals(target)) publishStoredDecision(id);
    return changed;
  }

  /** 待审批列表保持原协议，只返回 PENDING。 */
  public List<PendingToolCall> listPending() {
    return mapper.selectList(
        new LambdaQueryWrapper<PendingToolCall>()
            .eq(PendingToolCall::getStatus, "PENDING")
            .orderByDesc(PendingToolCall::getCreatedAt)
            .last("LIMIT 200"));
  }

  /** 供主人核对的执行中和未知结果列表，调用入口必须鉴权。 */
  public List<PendingToolCall> listRecovery() {
    return mapper.selectList(
        new LambdaQueryWrapper<PendingToolCall>()
            .in(PendingToolCall::getStatus, "PREPARING", "EXECUTING", "UNCERTAIN")
            .orderByAsc(PendingToolCall::getCreatedAt)
            .last("LIMIT 200"));
  }

  /**
   * 重投数据库终态；审计或监听器失败时保留 event_pending，供后台继续投递。
   *
   * @param id 已持久化终态的审批 ID
   */
  public void publishStoredDecision(Long id) {
    try {
      PendingToolCall pending = mapper.selectById(id);
      if (pending == null
          || !Set.of("EXECUTED", "FAILED", "REJECTED").contains(pending.getStatus())) return;
      auditStore.recordOutcome(pending.getAuditId(), "APPROVAL_" + pending.getStatus());
      eventPublisher.publishEvent(
          new ToolApprovalDecisionEvent(
              id,
              pending.getToolName(),
              pending.getTaskId(),
              pending.getAgentName(),
              pending.getStatus(),
              "EXECUTED".equals(pending.getStatus()),
              pending.getResultContent()));
      mapper.markDelivered(id, pending.getStatus(), pending.getExecutionToken());
    } catch (Exception e) {
      log.warn("[tool-approval] result delivery deferred id={}", id, e);
    }
  }

  /** 依据记录返回已有结果，不在恢复路径重新执行工具。 */
  private McpToolResult stateResult(PendingToolCall pending) {
    if (pending == null) return McpToolResult.error("pending tool call not found");
    return switch (pending.getStatus()) {
      case "EXECUTED" -> McpToolResult.ok(pending.getResultContent());
      case "UNCERTAIN" ->
          McpToolResult.uncertain("owner reconciliation required: " + pending.getId());
      case "PENDING", "PREPARING", "EXECUTING" -> McpToolResult.pendingApproval(pending.getId());
      default -> McpToolResult.error("approval is " + pending.getStatus());
    };
  }

  private LocalDateTime deadline() {
    return LocalDateTime.now().plusSeconds(Math.max(60, properties.getExecutionTimeoutSeconds()));
  }

  private void notifyOwner(PendingToolCall pending) {
    try {
      String channel = ownerIdentityService.defaultChannel();
      String text =
          "【工具审批】id="
              + pending.getId()
              + " tool="
              + pending.getToolName()
              + " status="
              + pending.getStatus()
              + "; 未知结果须核对后 POST /api/mcp/reconcile，不能直接重试。";
      messageDeliveryService.send(
          channel,
          ownerIdentityService.ownerIdFor(channel),
          text,
          MessageDeliveryService.newRequestId("tool-approval"));
    } catch (Exception e) {
      log.warn("[tool-approval] owner notification failed id={}", pending.getId(), e);
    }
  }
}
