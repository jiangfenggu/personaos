package com.personaos.orchestration;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.agent.TaskRunContext;
import com.personaos.runtime.TaskSnapshotStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 计划与步骤的唯一写入口。
 *
 * <p>与 {@code TaskSnapshotStore} 同一纪律：状态迁移走条件 UPDATE，多表写入包在事务里，
 * 调用方不得绕过本类直接操作 mapper 改状态。计划的聚合状态（task_plan.status）由本类
 * 在步骤终态落定时同步推导写入。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlanStore {

    private final TaskPlanMapper planMapper;
    private final TaskPlanStepMapper stepMapper;
    private final TaskSnapshotStore snapshotStore;

    /**
     * 按任务 ID 读取计划；不存在则按模板创建（幂等）。
     *
     * <p>幂等靠 task_id 唯一约束：并发/重跑时插入冲突直接读回已有计划，
     * 不会出现同一任务两份计划。</p>
     *
     * @param taskId 任务 ID
     * @param definition 计划模板；为 null 时只读不创建
     * @return 计划；无计划且无模板时返回空
     */
    @Transactional
    public Optional<TaskPlan> findOrCreate(String taskId, PlanDefinition definition) {
        TaskPlan existing = planMapper.selectOne(new LambdaQueryWrapper<TaskPlan>()
                .eq(TaskPlan::getTaskId, taskId));
        if (existing != null) {
            return Optional.of(existing);
        }
        if (definition == null) {
            return Optional.empty();
        }
        LocalDateTime now = LocalDateTime.now();
        TaskPlan plan = TaskPlan.builder()
                .taskId(taskId)
                .planSource(TaskPlan.SOURCE_STATIC)
                .status(TaskPlan.STATUS_ACTIVE)
                .createdAt(now)
                .updatedAt(now)
                .build();
        if (planMapper.insertIfAbsent(plan) == 0) {
            // 并发创建输了：读回赢家的计划。
            return Optional.ofNullable(planMapper.selectOne(new LambdaQueryWrapper<TaskPlan>()
                    .eq(TaskPlan::getTaskId, taskId)));
        }
        int order = 1;
        for (PlanDefinition.StepTemplate template : definition.steps()) {
            stepMapper.insert(TaskPlanStep.builder()
                    .planId(plan.getId())
                    .stepOrder(order++)
                    .stepKey(template.stepKey())
                    .stepType(template.stepType())
                    .inputJson(template.input())
                    .status(TaskPlanStep.STATUS_PENDING)
                    .retryCount(0)
                    .maxRetries(Math.max(1, template.maxRetries()))
                    .updatedAt(now)
                    .build());
        }
        log.info("[plan] created taskId={} planId={} steps={}", taskId, plan.getId(), definition.steps().size());
        return Optional.of(plan);
    }

    /**
     * 按执行顺序列出计划的全部步骤。
     */
    public List<TaskPlanStep> listSteps(Long planId) {
        return stepMapper.selectList(new LambdaQueryWrapper<TaskPlanStep>()
                .eq(TaskPlanStep::getPlanId, planId)
                .orderByAsc(TaskPlanStep::getStepOrder));
    }

    /**
     * 校验任务租约并占位步骤；当前租约可以恢复崩溃遗留的 RUNNING 步骤。
     * 调用方只可恢复幂等或无外部写副作用的步骤。
     */
    @Transactional
    public boolean claimStep(TaskRunContext context, Long stepId) {
        TaskPlanStep current = requireStep(context, stepId);
        return TaskPlanStep.STATUS_RUNNING.equals(current.getStatus())
                || (TaskPlanStep.STATUS_PENDING.equals(current.getStatus()) && stepMapper.claimStep(stepId) == 1);
    }

    /**
     * 步骤完成：回填输出并置 DONE。
     */
    @Transactional
    public void completeStep(TaskRunContext context, TaskPlanStep step, Map<String, Object> output) {
        requireStep(context, step.getId());
        requireUpdated(stepMapper.completeRunning(step.getId(), output), step.getId());
    }

    /**
     * 审批门挂起：记录审批关联键并置 SUSPENDED，等决策事件回流。
     */
    @Transactional
    public boolean suspendStep(TaskRunContext context, Long stepId, String pendingRef) {
        requireStep(context, stepId);
        if (pendingRef == null || pendingRef.isBlank()) {
            throw new IllegalArgumentException("approval reference is required");
        }
        return stepMapper.suspendStep(stepId, pendingRef) == 1;
    }

    /**
     * 步骤失败。若重试预算未耗尽则回 PENDING（下轮重跑），耗尽则留在 FAILED
     * 并把计划推到 FAILED 终态。
     *
     * @return true 表示已安排重试；false 表示预算耗尽、计划已判死
     */
    @Transactional
    public boolean failStep(TaskRunContext context, TaskPlanStep step, String errorMessage) {
        TaskPlanStep current = requireStep(context, step.getId());
        requireUpdated(stepMapper.failRunning(current.getId(), errorMessage), current.getId());
        if (stepMapper.resetForRetry(step.getId()) == 1) {
            log.info("[plan] step retry scheduled stepId={} key={} retry={}/{}",
                    current.getId(), current.getStepKey(), current.getRetryCount() + 1, current.getMaxRetries());
            return true;
        }
        updatePlanStatus(current.getPlanId(), TaskPlan.STATUS_FAILED);
        return false;
    }

    /**
     * 将计划推进到终态/聚合状态。
     */
    @Transactional
    public void markPlanStatus(TaskRunContext context, Long planId, String status) {
        snapshotStore.requireActiveClaim(context.taskId(), context.leaseOwner());
        requirePlan(context, planId);
        if (!TaskPlan.STATUS_DONE.equals(status)) {
            throw new IllegalArgumentException("only completed plans may be marked directly");
        }
        Long unfinished = stepMapper.selectCount(new LambdaQueryWrapper<TaskPlanStep>()
                .eq(TaskPlanStep::getPlanId, planId)
                .notIn(TaskPlanStep::getStatus, TaskPlanStep.STATUS_DONE, TaskPlanStep.STATUS_SKIPPED));
        if (unfinished != 0) {
            throw new IllegalStateException("plan has unfinished steps: " + planId);
        }
        updatePlanStatus(planId, status);
    }

    /** 调用方已持有对应任务行锁；始终从数据库核对计划归属和当前状态。 */
    private TaskPlan requirePlan(TaskRunContext context, Long planId) {
        TaskPlan plan = planMapper.selectById(planId);
        if (plan == null || !context.taskId().equals(plan.getTaskId())
                || !TaskPlan.STATUS_ACTIVE.equals(plan.getStatus())) {
            throw new IllegalStateException("plan is not active for this task: " + planId);
        }
        return plan;
    }

    /** 每次写入先锁任务，再读步骤；不能信任旧 Worker 内存中的步骤或 planId。 */
    private TaskPlanStep requireStep(TaskRunContext context, Long stepId) {
        snapshotStore.requireActiveClaim(context.taskId(), context.leaseOwner());
        TaskPlanStep current = stepMapper.selectById(stepId);
        if (current == null) {
            throw new IllegalStateException("plan step missing: " + stepId);
        }
        requirePlan(context, current.getPlanId());
        return current;
    }

    /** 在已锁定任务的短事务中修改聚合状态，不持锁执行实际步骤。 */
    private void updatePlanStatus(Long planId, String status) {
        TaskPlan plan = planMapper.selectById(planId);
        plan.setStatus(status);
        plan.setUpdatedAt(LocalDateTime.now());
        if (planMapper.updateById(plan) != 1) {
            throw new IllegalStateException("plan changed while updating: " + planId);
        }
    }

    /** 条件写入失败时交回任务级恢复，不让旧结果继续驱动后续步骤。 */
    private void requireUpdated(int changed, Long stepId) {
        if (changed != 1) {
            throw new IllegalStateException("plan step changed while updating: " + stepId);
        }
    }

    /**
     * 按审批关联键找回挂起步骤（审批事件回流入口，M2 使用）。
     */
    public Optional<TaskPlanStep> findSuspendedByPendingRef(String pendingRef) {
        return Optional.ofNullable(stepMapper.selectOne(new LambdaQueryWrapper<TaskPlanStep>()
                .eq(TaskPlanStep::getPendingRef, pendingRef)
                .eq(TaskPlanStep::getStatus, TaskPlanStep.STATUS_SUSPENDED)
                .last("LIMIT 1")));
    }
}
