package com.personaos.cognition.rules;

import com.personaos.cognition.DecisionContext;
import org.jeasy.rules.annotation.Action;
import org.jeasy.rules.annotation.Condition;
import org.jeasy.rules.annotation.Priority;
import org.jeasy.rules.annotation.Rule;
import org.jeasy.rules.api.Facts;

/**
 * 规则：主人发的消息直接批准
 * 优先级1（最先执行，主人消息不用走后续规则）
 */
@Rule(name = "主人消息直通", description = "主人发的消息直接批准，不走其他规则")
public class OwnerDirectApproveRule {
    /**
     * 规则优先级，数值越小越先评估。
     *
     * @return 优先级
     */

    @Priority
    public int priority() { return 1; }
    /**
     * 判断规则条件是否命中。
     *
     * <p>主人直批规则：主人私聊可信指令可直接批准。</p>
     *
     * @param facts 决策事实
     * @return 命中返回 {@code true}
     */

    @Condition
    public boolean when(Facts facts) {
        DecisionContext ctx = facts.get("ctx");
        return !ctx.hasDecision() && ctx.isOwner();
    }
    /**
     * 条件命中后写入裁决结果到 facts。
     *
     * @param facts 决策事实（输出侧）
     */

    @Action
    public void then(Facts facts) {
        DecisionContext ctx = facts.get("ctx");
        ctx.setDecision("APPROVE");
        ctx.setReason("主人消息，直接处理");
    }
}
