package com.personaos.cognition.rules;

import com.personaos.cognition.DecisionContext;
import org.jeasy.rules.annotation.Action;
import org.jeasy.rules.annotation.Condition;
import org.jeasy.rules.annotation.Priority;
import org.jeasy.rules.annotation.Rule;
import org.jeasy.rules.api.Facts;
import java.util.List;

/**
 * 规则：消息含金融关键词 → 挂起等主人审批
 * 优先级2（高优先，仅次于主人消息直通）
 */
@Rule(name = "金融关键词挂起", description = "消息含支付/转账等关键词，挂起等主人审批")
public class FinancialKeywordRule {

    /**
     * 内部方法 of。
     */

    private static final List<String> FINANCIAL_KEYWORDS = List.of(
        "转账", "付款", "支付", "打款", "红包", "充值","借钱",
        "银行卡", "支付宝", "微信支付", "汇款"
    );
    /**
     * 规则优先级，数值越小越先评估。
     *
     * @return 优先级
     */

    @Priority
    public int priority() { return 2; }
    /**
     * 判断规则条件是否命中。
     *
     * <p>财务关键字规则：命中资金/转账等词时提高风险。</p>
     *
     * @param facts 决策事实
     * @return 命中返回 {@code true}
     */

    @Condition
    public boolean when(Facts facts) {
        DecisionContext ctx = facts.get("ctx");
        if (ctx.hasDecision()) return false;
        return FINANCIAL_KEYWORDS.stream()
                .anyMatch(ctx::contentContains);
    }
    /**
     * 条件命中后写入裁决结果到 facts。
     *
     * @param facts 决策事实（输出侧）
     */

    @Action
    public void then(Facts facts) {
        DecisionContext ctx = facts.get("ctx");
        ctx.setDecision("SUSPEND");
        ctx.setReason("消息涉及金融操作，需要主人审批");
    }
}
