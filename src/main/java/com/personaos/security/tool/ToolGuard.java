package com.personaos.security.tool;

import com.personaos.security.RiskLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 工具调用安全闸门——接入 MCP / 执行 Agent 的强制前置。
 *
 * <p>任何工具在真正执行<b>之前</b>必须先经过 {@link #authorize}：它把"工具→风险"
 * （{@link ToolRiskPolicy}）和"风险→裁决"（{@link ApprovalPolicy}）串起来，并把每次裁决
 * 写入审计（{@link ToolCallAuditStore}）。调用方据返回的裁决决定执行、生成审批草稿或拒绝。</p>
 *
 * <p>这层先于 MCP 落地，是系统说明"分级执行器 + 高权限强制挂起审批"的策略骨架。当前只做
 * 裁决与审计，不实际执行工具——执行与草稿生成留待 MCP / 执行 Agent 接入时复用本闸门。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolGuard {

    private final ToolRiskPolicy toolRiskPolicy;
    private final ApprovalPolicy approvalPolicy;
    private final ToolCallAuditStore auditStore;

    /**
     * 对一次工具调用做安全裁决并记录审计。
     *
     * @param request 工具调用请求
     * @return 裁决结果（含风险等级与审计 ID）
     */
    public ToolAuthorization authorize(ToolCallRequest request) {
        RiskLevel risk = toolRiskPolicy.riskOf(request.toolName());
        ToolDecision decision = approvalPolicy.decide(risk);
        Long auditId = auditStore.record(request, risk, decision);
        log.info("[tool-guard] tool={} risk={} decision={} task={} agent={}",
                request.toolName(), risk, decision, request.taskId(), request.agentName());
        return new ToolAuthorization(decision, risk, auditId);
    }
}
