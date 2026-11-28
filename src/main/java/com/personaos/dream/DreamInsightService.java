package com.personaos.dream;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 做梦机制的应用服务。
 *
 * <p>该服务串起完整流程：收集事实、运行规则、去重、保存洞察、更新审核状态。
 * 它是 {@link DreamController} 和 {@link NightlyDreamJob} 的主要入口。</p>
 *
 * <p>审核和动作状态分别持久化。同结论幂等，相反终态拒绝；批准创建一次受限动作。
 * 草稿补偿在事务外执行，候选与动作完成同事务；失败需显式重试，崩溃由恢复器接续。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DreamInsightService {

    private final DreamInsightMapper dreamInsightMapper;
    private final DreamInputCollector dreamInputCollector;
    private final DreamEngine dreamEngine;
    private final DreamActionExecutor dreamActionExecutor;
    private final DreamActionStore actionStore;

    /**
     * 批准结果：既包含更新后的洞察，也包含消费 {@code proposedAction} 的动作结果。
     *
     * <p>把两者一起返回，是为了让调用方（控制台）能立刻看到"批准之后系统实际做了什么"：
     * 是直接执行了安全动作，还是转成了待确认候选规则。</p>
     *
     * @param insight 更新为 APPROVED 的洞察
     * @param actionResult 建议动作的消费结果
     */
    public record ApproveResult(DreamInsight insight, DreamActionExecutor.ActionResult actionResult) {
    }

    /**
     * 对指定时间窗口运行一次做梦分析。
     *
     * <p>调用链为 {@link DreamInputCollector#collect(LocalDateTime, LocalDateTime)}
     * -> {@link DreamEngine#analyze(DreamInput)} -> 去重 -> 插入 {@code dream_insight}。
     * 该方法适合定时任务、后台管理按钮或测试脚本复用。</p>
     *
     * @param from 窗口开始时间，包含
     * @param to 窗口结束时间，不包含
     * @return 本次新插入的洞察；已存在的待审核重复洞察不会返回
     */
    public List<DreamInsight> runDream(LocalDateTime from, LocalDateTime to) {
        DreamInput input = dreamInputCollector.collect(from, to);
        List<DreamInsight> candidates = dreamEngine.analyze(input);
        List<DreamInsight> saved = new ArrayList<>();
        for (DreamInsight candidate : candidates) {
            if (dreamInsightMapper.insertPending(candidate) == 1) {
                saved.add(candidate);
            }
        }
        return saved;
    }

    /**
     * 对最近 N 小时运行做梦分析。
     *
     * <p>{@code hours} 会被限制在 {@code 1..168}，防止接口误传过大窗口导致一次读取
     * 太多事实。REST 用法：{@code POST /api/dream/run?hours=24}。</p>
     *
     * @param hours 回看小时数
     * @return 本次新插入的洞察
     */
    public List<DreamInsight> runDreamForLastHours(int hours) {
        int normalizedHours = Math.max(1, Math.min(hours, 168));
        LocalDateTime to = LocalDateTime.now();
        return runDream(to.minusHours(normalizedHours), to);
    }

    /**
     * 查询梦境洞察列表。
     *
     * <p>REST 用法：
     * {@code GET /api/dream/insights?reviewStatus=PENDING_REVIEW&insightType=RECALL_GAP&limit=50}。
     * {@code reviewStatus} 和 {@code insightType} 为空时不过滤；{@code limit} 会限制在
     * {@code 1..200}，并按 {@code created_at} 倒序返回。</p>
     *
     * @param reviewStatus 可选审核状态，见 {@link DreamReviewStatus}
     * @param insightType 可选洞察类型，见 {@link DreamInsightType}
     * @param limit 最大返回数量
     * @return 匹配条件的洞察列表
     */
    public List<DreamInsight> list(String reviewStatus, String insightType, int limit) {
        LambdaQueryWrapper<DreamInsight> wrapper = new LambdaQueryWrapper<DreamInsight>()
                .orderByDesc(DreamInsight::getCreatedAt)
                .last("LIMIT " + Math.max(1, Math.min(limit, 200)));
        if (StringUtils.hasText(reviewStatus)) {
            wrapper.eq(DreamInsight::getReviewStatus, reviewStatus.trim().toUpperCase());
        }
        if (StringUtils.hasText(insightType)) {
            wrapper.eq(DreamInsight::getInsightType, insightType.trim().toUpperCase());
        }
        return dreamInsightMapper.selectList(wrapper);
    }

    /**
     * 批准一条洞察，并消费它的建议动作，形成做梦机制的学习闭环。
     *
     * <p>批准分两步：先把审核状态置为 {@code APPROVED}，再交给 {@link DreamActionExecutor}
     * 消费 {@code proposed_action}——安全可逆动作（如过期草稿补偿）直接执行，其余动作转成
     * {@code hypothesis_rule} 候选等待主人二次确认，绝不在此直接改画像/规则/记忆。
     * 动作执行结果与洞察一起回传，便于控制台展示"批准后到底发生了什么"。REST 用法：
     * {@code POST /api/dream/insights/{id}/approve}。</p>
     *
     * @param id {@code dream_insight.id}
     * @return 洞察及其动作执行结果
     * @throws DreamInsightNotFoundException 当指定 ID 不存在时抛出
     */
    public ApproveResult approve(Long id) {
        DreamActionStore.Review review = actionStore.review(id, DreamReviewStatus.APPROVED);
        if (review.changed()) executePending(id);
        return storedResult(id);
    }

    /**
     * 拒绝一条洞察。
     *
     * <p>当前只记录审核结论，不会删除原始洞察，便于后续审计和调参。REST 用法：
     * {@code POST /api/dream/insights/{id}/reject}。</p>
     *
     * @param id {@code dream_insight.id}
     * @return 更新后的洞察
     * @throws DreamInsightNotFoundException 当指定 ID 不存在时抛出
     */
    public DreamInsight reject(Long id) {
        return actionStore.review(id, DreamReviewStatus.REJECTED).insight();
    }

    /**
     * 已核查失败或历史未知结果后显式重试，相同审核请求不会进入此路径。
     * @param id 已批准洞察 ID
     * @return 持久审核及动作结果
     */
    public ApproveResult retryAction(Long id) {
        if (actionStore.retry(id)) executePending(id);
        return storedResult(id);
    }

    /**
     * 领取并执行一次待执行动作；恢复任务与首次批准共用此入口。
     * @param id 已批准洞察 ID
     */
    public void executePending(Long id) {
        DreamInsight attempt = actionStore.claim(id);
        if (attempt == null) return;
        try {
            if (DreamActionExecutor.isSafeAction(attempt)) {
                actionStore.complete(attempt, dreamActionExecutor.execute(attempt));
            } else {
                actionStore.executeCandidate(attempt);
            }
        } catch (Exception e) {
            log.warn("[dream-action] execution failed insightId={}", id, e);
            // 原事务已回滚，再单独持久化失败。数据库仍不可用时保留 RUNNING，恢复器会捞取。
            actionStore.complete(attempt, DreamActionExecutor.ActionResult.failed("动作执行失败，请检查服务日志后重试"));
        }
    }

    private ApproveResult storedResult(Long id) {
        DreamInsight insight = actionStore.get(id);
        String outcome = "SUCCEEDED".equals(insight.getActionStatus()) || "FAILED".equals(insight.getActionStatus())
                ? insight.getActionOutcome() : insight.getActionStatus();
        return new ApproveResult(insight, new DreamActionExecutor.ActionResult(outcome,
                insight.getActionDetail(), insight.getActionAffected() == null ? 0 : insight.getActionAffected(), insight.getActionRuleId()));
    }
}
