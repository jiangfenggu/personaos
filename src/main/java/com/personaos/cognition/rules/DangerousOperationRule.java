package com.personaos.cognition.rules;


import com.personaos.cognition.DecisionContext;
import org.jeasy.rules.annotation.Action;
import org.jeasy.rules.annotation.Condition;
import org.jeasy.rules.annotation.Priority;
import org.jeasy.rules.annotation.Rule;
import org.jeasy.rules.api.Facts;
import java.util.List;

/**
 * 规则：危险操作词 → 挂起审批
 * 优先级4
 */
@Rule(name = "危险操作挂起", description = "包含删除/清空等危险词，挂起审批")
public class DangerousOperationRule {

    /**
     * 内部方法 of。
     */

    private static final List<String> DANGER_KEYWORDS = List.of(
        "删除所有", "清空数据", "格式化", "卸载", "销毁账号"
    );
    /**
     * 规则优先级，数值越小越先评估。
     *
     * @return 优先级
     */

    @Priority
    public int priority() { return 4; }
    /**
     * 判断规则条件是否命中。
     *
     * <p>危险操作识别规则：命中高危意图时提高风险并倾向拒绝或审批。</p>
     *
     * @param facts 决策事实
     * @return 命中返回 {@code true}
     */

    @Condition
    public boolean when(Facts facts) {
        DecisionContext ctx = facts.get("ctx");
        if (ctx.hasDecision()) return false;
        return DANGER_KEYWORDS.stream().anyMatch(ctx::contentContains);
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
        ctx.setReason("检测到危险操作关键词，需要确认");
    }
}
