package com.personaos.security.tool;

import com.personaos.security.RiskLevel;

/**
 * {@link ToolGuard} 的裁决结果。
 *
 * @param decision 裁决：允许 / 需审批 / 拒绝
 * @param risk 该工具被评定的风险等级
 * @param auditId 本次裁决写入的审计记录 ID，便于事后追溯
 */
public record ToolAuthorization(ToolDecision decision, RiskLevel risk, Long auditId) {
    /**
     * 是否直接允许执行。
     *
     * @return 允许返回 {@code true}
     */

    public boolean allowed() {
        return decision == ToolDecision.ALLOW;
    }
    /**
     * 是否需要人工审批后才能执行。
     *
     * @return 需要审批返回 {@code true}
     */

    public boolean needsApproval() {
        return decision == ToolDecision.REQUIRE_APPROVAL;
    }
    /**
     * 是否被拒绝执行。
     *
     * @return 拒绝返回 {@code true}
     */

    public boolean denied() {
        return decision == ToolDecision.DENY;
    }
}
