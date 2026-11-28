package com.personaos.dream;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 梦境审核及动作的事务边界。
 * <p>行锁仅覆盖数据库读写。草稿补偿在外部执行；创建候选与动作结果在同一事务提交。
 * 所有完成写入同时核对 token 与期限，失效执行者不能覆盖恢复后的结果。</p>
 */
@Service
@RequiredArgsConstructor
public class DreamActionStore {
    private final DreamInsightMapper mapper;
    private final DreamActionExecutor executor;

    /** @param insight 审核后记录 @param changed 是否首次作出该审核结论 */
    public record Review(DreamInsight insight, boolean changed) { }

    /**
     * 审核终态不可覆盖，同结论幂等；批准与 PENDING 动作原子持久化。
     * @param id 洞察 ID
     * @param target APPROVED 或 REJECTED
     * @return 记录和是否首次审核
     */
    @Transactional
    public Review review(Long id, DreamReviewStatus target) {
        if (target != DreamReviewStatus.APPROVED && target != DreamReviewStatus.REJECTED) {
            throw new IllegalArgumentException("invalid review target");
        }
        DreamInsight current = lock(id);
        if (target.name().equals(current.getReviewStatus())) return new Review(current, false);
        if (!DreamReviewStatus.PENDING_REVIEW.name().equals(current.getReviewStatus())) {
            throw new DreamReviewConflictException("审核已有结论，不能覆盖：" + current.getReviewStatus());
        }
        var update = new LambdaUpdateWrapper<DreamInsight>().eq(DreamInsight::getId, id)
                .eq(DreamInsight::getReviewStatus, DreamReviewStatus.PENDING_REVIEW.name())
                .set(DreamInsight::getReviewStatus, target.name())
                .set(DreamInsight::getReviewedAt, LocalDateTime.now());
        if (target == DreamReviewStatus.APPROVED) update.set(DreamInsight::getActionStatus, "PENDING");
        if (mapper.update(null, update) != 1) throw new DreamReviewConflictException("审核状态已变化");
        return new Review(get(id), true);
    }

    /**
     * 显式重新开放失败或历史未知动作，重复点击不重新执行当前尝试。
     * @param id 洞察 ID
     * @return 是否创建了一次待执行动作
     */
    @Transactional
    public boolean retry(Long id) {
        DreamInsight current = lock(id);
        if (!"APPROVED".equals(current.getReviewStatus())) throw new DreamReviewConflictException("洞察尚未批准");
        if (List.of("PENDING", "RUNNING", "SUCCEEDED").contains(current.getActionStatus())) return false;
        if (!List.of("FAILED", "LEGACY_REVIEW").contains(current.getActionStatus())) {
            throw new DreamReviewConflictException("该动作不可重试");
        }
        mapper.update(null, new LambdaUpdateWrapper<DreamInsight>().eq(DreamInsight::getId, id)
                .set(DreamInsight::getActionStatus, "PENDING").set(DreamInsight::getActionToken, null)
                .set(DreamInsight::getActionDeadline, null));
        return true;
    }

    /**
     * 领取新动作或恢复过期尝试；只供当前幂等动作和数据库候选使用。
     * @param id 洞察 ID
     * @return 领取后的记录，已有有效尝试或终态时为空
     */
    @Transactional
    public DreamInsight claim(Long id) {
        DreamInsight current = lock(id);
        LocalDateTime now = LocalDateTime.now(); // 取得锁后检查期限。
        boolean expired = "RUNNING".equals(current.getActionStatus())
                && current.getActionDeadline() != null && !current.getActionDeadline().isAfter(now);
        if (!"APPROVED".equals(current.getReviewStatus())
                || (!"PENDING".equals(current.getActionStatus()) && !expired)) return null;
        mapper.update(null, new LambdaUpdateWrapper<DreamInsight>().eq(DreamInsight::getId, id)
                .set(DreamInsight::getActionStatus, "RUNNING")
                .set(DreamInsight::getActionToken, UUID.randomUUID().toString())
                .set(DreamInsight::getActionDeadline, now.plusMinutes(5))
                .set(DreamInsight::getActionAttempts, current.getActionAttempts() == null ? 1 : current.getActionAttempts() + 1));
        return get(id);
    }

    /**
     * 候选创建与完成状态共用事务，崩溃不会留下仅创建候选而未记结果的窗口。
     * @param attempt 当前尝试
     * @return 是否成功完成
     */
    @Transactional
    public boolean executeCandidate(DreamInsight attempt) {
        DreamInsight current = lock(attempt.getId());
        if (!active(current, attempt.getActionToken())) return false;
        if (DreamActionExecutor.isSafeAction(current)) throw new IllegalArgumentException("safe action must run outside transaction");
        if (!writeResult(current, executor.execute(current))) {
            // 执行期间过期时连候选一起回滚，不能提交未记完成的副作用。
            throw new DreamReviewConflictException("动作尝试已过期");
        }
        return true;
    }

    /**
     * 回填事务外的幂等补偿结果，旧 token 和过期尝试一律拒绝。
     * @param attempt 执行时的尝试
     * @param result 动作结果
     * @return 是否仍有权完成
     */
    @Transactional
    public boolean complete(DreamInsight attempt, DreamActionExecutor.ActionResult result) {
        DreamInsight current = lock(attempt.getId());
        return active(current, attempt.getActionToken()) && writeResult(current, result);
    }

    /** @param id 洞察 ID @return 当前持久记录 */
    public DreamInsight get(Long id) {
        DreamInsight insight = mapper.selectById(id);
        if (insight == null) throw new DreamInsightNotFoundException(id);
        return insight;
    }

    /** @return 有待执行或已过期的批准记录，失败必须显式重试 */
    public List<DreamInsight> recoverable() {
        return mapper.selectList(new LambdaQueryWrapper<DreamInsight>().eq(DreamInsight::getReviewStatus, "APPROVED")
                .and(q -> q.eq(DreamInsight::getActionStatus, "PENDING").or(r -> r.eq(DreamInsight::getActionStatus, "RUNNING")
                        .le(DreamInsight::getActionDeadline, LocalDateTime.now())))
                .orderByAsc(DreamInsight::getId).last("LIMIT 50"));
    }

    private DreamInsight lock(Long id) {
        DreamInsight insight = mapper.selectOne(new LambdaQueryWrapper<DreamInsight>().eq(DreamInsight::getId, id).last("FOR UPDATE"));
        if (insight == null) throw new DreamInsightNotFoundException(id);
        return insight;
    }

    private boolean active(DreamInsight insight, String token) {
        return "APPROVED".equals(insight.getReviewStatus()) && "RUNNING".equals(insight.getActionStatus())
                && token != null && token.equals(insight.getActionToken())
                && insight.getActionDeadline() != null && insight.getActionDeadline().isAfter(LocalDateTime.now());
    }

    private boolean writeResult(DreamInsight insight, DreamActionExecutor.ActionResult result) {
        if (result == null) throw new IllegalArgumentException("action returned no result");
        return mapper.update(null, new LambdaUpdateWrapper<DreamInsight>().eq(DreamInsight::getId, insight.getId())
                .eq(DreamInsight::getActionToken, insight.getActionToken()).eq(DreamInsight::getActionStatus, "RUNNING")
                .gt(DreamInsight::getActionDeadline, LocalDateTime.now())
                .set(DreamInsight::getActionStatus, "FAILED".equals(result.outcome()) ? "FAILED" : "SUCCEEDED")
                .set(DreamInsight::getActionOutcome, result.outcome()).set(DreamInsight::getActionDetail, result.detail())
                .set(DreamInsight::getActionAffected, result.affected()).set(DreamInsight::getActionRuleId, result.hypothesisRuleId())
                .set(DreamInsight::getActionDeadline, null)) == 1;
    }
}
