package com.personaos.orchestration;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.Map;

/**
 * task_plan_step 表访问入口。
 *
 * <p>状态迁移使用条件 UPDATE（带旧状态 WHERE 守卫），由 PlanStore 在校验任务租约的
 * 短事务中调用。步骤占位保护状态写入；崩溃重跑的外部副作用仍须单独保证幂等。</p>
 */
@Mapper
public interface TaskPlanStepMapper extends BaseMapper<TaskPlanStep> {

    /** 只提交运行中步骤的输出，并清理之前的错误；JSONB 使用明确的类型映射。 */
    @Update("UPDATE task_plan_step SET status='DONE', "
            + "output_json=#{output,jdbcType=OTHER,typeHandler=com.personaos.infra.JsonMapTypeHandler}, "
            + "error_message=NULL, pending_ref=NULL, updated_at=now() WHERE id=#{id} AND status='RUNNING'")
    int completeRunning(@Param("id") Long id, @Param("output") Map<String, Object> output);

    /** 只允许 RUNNING 步骤失败，避免迟到结果覆盖已完成步骤。 */
    @Update("UPDATE task_plan_step SET status='FAILED', error_message=#{error}, updated_at=now() "
            + "WHERE id=#{id} AND status='RUNNING'")
    int failRunning(@Param("id") Long id, @Param("error") String error);

    /**
     * 原子占位：仅当步骤仍为 PENDING 时置为 RUNNING。
     *
     * @param id 步骤 ID
     * @return 受影响行数；0 表示已被其他执行占位或状态已变
     */
    @Update("UPDATE task_plan_step SET status = 'RUNNING', updated_at = now() "
            + "WHERE id = #{id} AND status = 'PENDING'")
    int claimStep(@Param("id") Long id);

    /**
     * 失败步骤回收重试：FAILED → PENDING 并累加重试计数（仅当预算未耗尽）。
     *
     * @param id 步骤 ID
     * @return 受影响行数；0 表示预算已耗尽或状态不是 FAILED
     */
    @Update("UPDATE task_plan_step SET status = 'PENDING', retry_count = retry_count + 1, "
            + "updated_at = now() WHERE id = #{id} AND status = 'FAILED' AND retry_count < max_retries")
    int resetForRetry(@Param("id") Long id);

    /**
     * 审批门挂起：RUNNING → SUSPENDED 并记录审批关联键。
     *
     * @param id 步骤 ID
     * @param pendingRef 审批记录关联键
     * @return 受影响行数
     */
    @Update("UPDATE task_plan_step SET status = 'SUSPENDED', pending_ref = #{pendingRef}, "
            + "updated_at = now() WHERE id = #{id} AND status = 'RUNNING'")
    int suspendStep(@Param("id") Long id, @Param("pendingRef") String pendingRef);
}
