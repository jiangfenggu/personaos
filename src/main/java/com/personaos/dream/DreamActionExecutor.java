package com.personaos.dream;

import com.personaos.approval.service.DraftService;
import com.personaos.memory.longterm.mapper.HypothesisRuleMapper;
import com.personaos.memory.longterm.model.HypothesisRule;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.dao.DataAccessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 做梦洞察的动作执行器（做梦闭环的“最后一公里”）。
 *
 * <p>在此之前，{@link DreamEngine} 生成的洞察带着 {@code proposedAction} 建议动作，但没有任何
 * 消费者，洞察批准后只是状态变成 {@code APPROVED}，建议动作是“死信”。本类负责在洞察被主人批准后
 * 真正消费 {@code proposedAction}，把做梦从“只写不读的巡检日志”变成一个真实闭环。</p>
 *
 * <p><b>安全边界（关键）</b>：只有<em>安全、可逆、幂等</em>的动作才允许自动执行，其余一律降级为
 * {@code hypothesis_rule} 候选，交回主人二次确认，绝不自动改变高风险状态。当前允许自动执行的动作：</p>
 * <ul>
 *   <li>{@code review_pending_draft}（草稿审批卡住）→ 调用 {@link DraftService#compensateExpiredDrafts()}。
 *       该动作只把“已经过期”的待审草稿走过期补偿，不发送消息、不改内容，天然幂等可逆。</li>
 * </ul>
 *
 * <p>其余动作类型（复查联系人画像、检查网关、复查召回覆盖、沉淀成功经验等）都不是可安全自动执行的操作，
 * 因此统一生成一条 {@code hypothesis_rule} 候选，让主人在治理台确认后再决定是否落地。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DreamActionExecutor {

    /** 可安全自动执行的动作：过期草稿补偿。与 {@link DreamEngine} proposedAction 里的 action 取值对应。 */
    static final String ACTION_REVIEW_PENDING_DRAFT = "review_pending_draft";

    /** 候选规则状态：待主人复核。 */
    private static final String STATUS_PENDING = "PENDING_REVIEW";

    /** 做梦沉淀出的候选规则类型，区别于记忆进化产出的 FACT_PATTERN / PROCEDURAL_PATH。 */
    private static final String RULE_TYPE_DREAM = "DREAM_INSIGHT";

    /** 做梦候选规则的占位 owner，保证 owner_id 非空且与个人事实候选区分。 */
    private static final String SYSTEM_OWNER = "__SYSTEM__";

    private final DraftService draftService;
    private final HypothesisRuleMapper hypothesisRuleMapper;

    /**
     * 动作执行结果。
     *
     * @param outcome 执行结果分类：{@code AUTO_EXECUTED}（安全动作已自动执行）、
     *                {@code CANDIDATE_CREATED}（已转为待确认候选）、{@code NOOP}（无可执行动作）、
     *                {@code FAILED}（执行过程中出错，已隔离）
     * @param detail 面向审计与前端展示的中文说明
     * @param affected 受影响条目数（自动执行时有意义，例如补偿的草稿数），其余为 0
     * @param hypothesisRuleId 转候选时生成的候选规则 ID，否则为 null
     */
    public record ActionResult(String outcome, String detail, int affected, Long hypothesisRuleId) {

        static ActionResult autoExecuted(String detail, int affected) {
            return new ActionResult("AUTO_EXECUTED", detail, affected, null);
        }

        static ActionResult candidate(String detail, Long hypothesisRuleId) {
            return new ActionResult("CANDIDATE_CREATED", detail, 0, hypothesisRuleId);
        }

        static ActionResult noop(String detail) {
            return new ActionResult("NOOP", detail, 0, null);
        }

        static ActionResult failed(String detail) {
            return new ActionResult("FAILED", detail, 0, null);
        }
    }

    /**
     * 消费一条已批准洞察的建议动作。
     *
     * <p>调用方（{@link DreamInsightService#approve(Long)}）保证只在洞察批准后调用。本方法按
     * {@code proposedAction.action} 分派：命中安全白名单则自动执行，否则转候选。整个过程对异常做隔离，
     * 单条洞察执行失败不会向上抛出破坏批准接口，只返回 {@code FAILED} 结果。</p>
     *
     * @param insight 已批准的洞察
     * @return 动作执行结果
     */
    public ActionResult execute(DreamInsight insight) {
        if (insight == null) {
            return ActionResult.noop("洞察为空，无可执行动作");
        }
        Map<String, Object> action = insight.getProposedAction();
        String actionName = action == null ? null : Objects.toString(action.get("action"), null);
        try {
            if (ACTION_REVIEW_PENDING_DRAFT.equals(actionName)) {
                return autoCompensateDrafts();
            }
            // 其余动作不属于可安全自动执行范围，统一转为待确认候选。
            return createCandidate(insight, actionName);
        } catch (DataAccessException e) {
            // PostgreSQL 错误必须穿过事务代理回滚；不能吞掉后继续写完成状态。
            throw e;
        } catch (Exception e) {
            // 执行失败必须隔离：批准动作本身已经完成，动作执行失败只记录，不反向破坏审批结果。
            log.warn("[做梦-执行] 洞察动作执行失败 insightId={} action={}", insight.getId(), actionName, e);
            return ActionResult.failed("动作执行失败：" + e.getMessage());
        }
    }

    /** @param insight 洞察 @return 是否是可在事务外恢复执行的幂等草稿补偿 */
    static boolean isSafeAction(DreamInsight insight) {
        return insight.getProposedAction() != null
                && ACTION_REVIEW_PENDING_DRAFT.equals(insight.getProposedAction().get("action"));
    }

    /**
     * 自动执行过期草稿补偿（安全、幂等、可逆）。
     */
    private ActionResult autoCompensateDrafts() {
        int compensated = draftService.compensateExpiredDrafts();
        log.info("[做梦-执行] 已自动补偿过期草稿 count={}", compensated);
        return ActionResult.autoExecuted("已自动补偿过期待审批草稿 " + compensated + " 条", compensated);
    }

    /**
     * 把不可自动执行的建议动作转成 {@code hypothesis_rule} 候选，交回主人确认。
     *
     * <p>候选携带原洞察的类型、摘要和建议动作，便于主人在治理台看清“做梦为什么建议这件事”。
     * 候选状态恒为 {@code PENDING_REVIEW}，不会自动生效。</p>
     */
    private ActionResult createCandidate(DreamInsight insight, String actionName) {
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("conditionKey", "dream|" + insight.getInsightType() + "|" + insight.getId());
        condition.put("insightType", insight.getInsightType());
        condition.put("dreamInsightId", insight.getId());

        Map<String, Object> ruleAction = new LinkedHashMap<>();
        ruleAction.put("kind", "DREAM_FOLLOW_UP");
        ruleAction.put("action", actionName == null ? "review" : actionName);
        ruleAction.put("summary", insight.getSummary());

        HypothesisRule rule = HypothesisRule.builder()
                .ownerId(SYSTEM_OWNER)
                .ruleType(RULE_TYPE_DREAM)
                .conditionKey("dream|" + insight.getInsightType() + "|" + insight.getId())
                .conditionJson(condition)
                .actionJson(ruleAction)
                .evidenceMemoryIds(null)
                .confidence(insight.getConfidence())
                .status(STATUS_PENDING)
                .createdAt(LocalDateTime.now())
                .build();
        if (hypothesisRuleMapper.insertDreamCandidate(rule) == 0) {
            HypothesisRule existing = hypothesisRuleMapper.selectOne(new LambdaQueryWrapper<HypothesisRule>()
                    .eq(HypothesisRule::getOwnerId, SYSTEM_OWNER).eq(HypothesisRule::getRuleType, RULE_TYPE_DREAM)
                    .eq(HypothesisRule::getConditionKey, rule.getConditionKey()));
            if (existing == null) throw new IllegalStateException("existing dream candidate disappeared");
            rule = existing;
        }
        log.info("[做梦-执行] 建议动作转为候选规则 insightId={} action={} ruleId={}",
                insight.getId(), actionName, rule.getId());
        return ActionResult.candidate("建议动作已转为待确认候选规则", rule.getId());
    }
}
