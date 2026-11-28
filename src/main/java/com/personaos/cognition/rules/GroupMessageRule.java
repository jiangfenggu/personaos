package com.personaos.cognition.rules;

import com.personaos.cognition.DecisionContext;
import org.jeasy.rules.annotation.Action;
import org.jeasy.rules.annotation.Condition;
import org.jeasy.rules.annotation.Priority;
import org.jeasy.rules.annotation.Rule;
import org.jeasy.rules.api.Facts;

/**
 * 规则：群消息不自动回复
 * 优先级3（先于普通规则，后于安全拦截）
 */
@Rule(name = "群消息拦截", description = "群消息只读，不自动回复，防止被群友操控")
public class GroupMessageRule {
    /**
     * 规则优先级，数值越小越先评估。
     *
     * @return 优先级
     */

    @Priority
    public int priority() { return 3; }
    /**
     * 判断规则条件是否命中。
     *
     * <p>群消息规则：群聊场景下的默认裁决策略。</p>
     *
     * @param facts 决策事实
     * @return 命中返回 {@code true}
     */

    @Condition
    public boolean when(Facts facts) {
        DecisionContext ctx = facts.get("ctx");
        return !ctx.hasDecision() && ctx.isGroup();
    }
    /**
     * 条件命中后写入裁决结果到 facts。
     *
     * @param facts 决策事实（输出侧）
     */

    @Action
    public void then(Facts facts) {
        DecisionContext ctx = facts.get("ctx");
        ctx.setDecision("REJECT");
        ctx.setReason("群消息只读，不自动回复");
    }
}
