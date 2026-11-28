package com.personaos.security.tool;

import com.personaos.security.RiskLevel;
import org.springframework.stereotype.Service;

/**
 * 风险等级到裁决的映射策略。
 *
 * <p>把"风险有多高"翻译成"该怎么处理"。默认映射对齐系统说明的分级执行器语义：</p>
 * <ul>
 *   <li>L0 公开只读 / L1 私有只读 → 允许（审计后执行）</li>
 *   <li>L2 生成草稿 / L3 外部写 → 需主人审批</li>
 *   <li>L4 高危（删除、shell、资金）→ 默认拒绝</li>
 *   <li>风险未知 → 保守地要求审批</li>
 * </ul>
 *
 * <p>裁决与"工具→风险"判定（{@link ToolRiskPolicy}）刻意分离：前者是稳定的安全策略，
 * 后者随接入的工具增多而扩展。</p>
 */
@Service
public class ApprovalPolicy {

    /**
     * 根据风险等级给出裁决。
     *
     * @param risk 风险等级，可为空
     * @return 裁决结果
     */
    public ToolDecision decide(RiskLevel risk) {
        if (risk == null) {
            return ToolDecision.REQUIRE_APPROVAL;
        }
        return switch (risk) {
            case L0_READ_PUBLIC, L1_READ_PRIVATE -> ToolDecision.ALLOW;
            case L2_GENERATE_DRAFT, L3_EXTERNAL_WRITE -> ToolDecision.REQUIRE_APPROVAL;
            case L4_DANGEROUS -> ToolDecision.DENY;
        };
    }
}
