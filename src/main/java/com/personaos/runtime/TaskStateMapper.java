package com.personaos.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * task_snapshot 表访问入口。
 *
 * <p>只保存任务的最新快照，查询当前状态时直接按 task_id 查这张表。</p>
 *
 * <p>除 MyBatis-Plus 提供的单表 CRUD 外，这里手写了三条调度专用 SQL：
 * {@link #claim}、{@link #renewLease}、{@link #findClaimable}、{@link #reclaim}。它们的共同点是
 * <b>原子条件更新</b>——把"判断是否可领取"和"标记为已领取"合并成一条带 WHERE 条件的
 * UPDATE，避免多个 worker / dispatcher 之间出现读后写竞态导致同一任务被执行两次。</p>
 */
@Mapper
public interface TaskStateMapper extends BaseMapper<TaskState> {

    /** 在调用方的短事务中锁定任务；步骤写入与任务回收/重新领取互斥。 */
    @Select("SELECT * FROM task_snapshot WHERE task_id = #{taskId} FOR UPDATE")
    TaskState lockForClaimCheck(@Param("taskId") String taskId);

    /** 仅当前有效租约持有者可提交结果或重试；领取标识每次必须唯一。 */
    @Update("UPDATE task_snapshot SET status=#{status}, current_step=#{step}, error_message=#{reason}, "
            + "draft_id=COALESCE(#{draftId}, draft_id), retry_count=COALESCE(#{retryCount}, retry_count), "
            + "claimed_by=NULL, lease_expires_at=NULL, updated_at=#{now} "
            + "WHERE task_id=#{taskId} AND status='RUNNING' AND claimed_by=#{owner} AND lease_expires_at >= #{now}")
    int finishClaim(@Param("taskId") String taskId, @Param("owner") String owner,
                    @Param("status") String status, @Param("step") String step,
                    @Param("reason") String reason, @Param("draftId") String draftId,
                    @Param("retryCount") Integer retryCount, @Param("now") LocalDateTime now);

    /** 审批回调的条件状态转换，不能覆盖正在执行或已完成的任务。 */
    @Update("UPDATE task_snapshot SET status=#{status}, current_step=#{step}, error_message=#{reason}, "
            + "claimed_by=NULL, lease_expires_at=NULL, updated_at=#{now} "
            + "WHERE task_id=#{taskId} AND status=#{expected}")
    int transitionFrom(@Param("taskId") String taskId, @Param("expected") String expected,
                       @Param("status") String status, @Param("step") String step,
                       @Param("reason") String reason, @Param("now") LocalDateTime now);

    /**
     * 原子领取一个任务。
     *
     * <p>只有当任务仍是 {@code READY} 且没有有效租约时才会成功（返回 1）。并发场景下
     * 多个执行者同时调用，数据库行级锁保证只有一个能把它从 READY 改成 RUNNING，其余返回 0。
     * 状态字符串直接写字面量，依赖 {@code TaskStatus} 的 {@code @EnumValue} 入库值。</p>
     *
     * @param taskId 任务 ID
     * @param worker 领取者标识
     * @param leaseExpiresAt 本次租约到期时间
     * @param now 当前时间，用于判断已有租约是否过期
     * @return 受影响行数：1 表示领取成功，0 表示已被他人领取或不可领取
     */
    @Update("UPDATE task_snapshot SET status = 'RUNNING', current_step = 'RUNNING', "
            + "claimed_by = #{worker}, lease_expires_at = #{leaseExpiresAt}, "
            + "last_heartbeat_at = #{now}, updated_at = #{now} "
            + "WHERE task_id = #{taskId} AND status = 'READY' "
            + "AND (lease_expires_at IS NULL OR lease_expires_at < #{now})")
    int claim(@Param("taskId") String taskId,
              @Param("worker") String worker,
              @Param("leaseExpiresAt") LocalDateTime leaseExpiresAt,
              @Param("now") LocalDateTime now);

    /**
     * 刷新运行中任务的租约心跳。
     *
     * <p>只有当前任务仍是 {@code RUNNING}、领取者仍是同一个 {@code worker}、并且旧租约尚未过期时
     * 才允许续租。这样可以避免一个已经卡死很久的旧执行线程在 Dispatcher 回收后又把租约抢回来，
     * 也可以避免 Redis 快路和 PostgreSQL 恢复路之间互相覆盖对方的领取权。</p>
     *
     * @param taskId 任务 ID
     * @param worker 当前持有租约的执行者标识
     * @param leaseExpiresAt 新的租约到期时间
     * @param now 当前心跳时间
     * @return 受影响行数：1 表示续租成功，0 表示任务状态/领取者/旧租约条件不匹配
     */
    @Update("UPDATE task_snapshot SET lease_expires_at = #{leaseExpiresAt}, "
            + "last_heartbeat_at = #{now}, updated_at = #{now} "
            + "WHERE task_id = #{taskId} AND status = 'RUNNING' "
            + "AND claimed_by = #{worker} "
            + "AND lease_expires_at IS NOT NULL AND lease_expires_at >= #{now}")
    int renewLease(@Param("taskId") String taskId,
                   @Param("worker") String worker,
                   @Param("leaseExpiresAt") LocalDateTime leaseExpiresAt,
                   @Param("now") LocalDateTime now);

    /**
     * 扫描可领取任务。
     *
     * <p>条件：READY、已到计划时间、无有效租约。按优先级和创建时间排序，保证高优先级
     * 和更早创建的任务先被处理。仅返回有限条数，避免一次把整张表读进内存。</p>
     *
     * @param now 当前时间
     * @param limit 返回条数上限
     * @return 候选可领取任务快照
     */
    @Select("SELECT * FROM task_snapshot WHERE status = 'READY' "
            + "AND (scheduled_at IS NULL OR scheduled_at <= #{now}) "
            + "AND (lease_expires_at IS NULL OR lease_expires_at < #{now}) "
            + "ORDER BY priority ASC NULLS LAST, created_at ASC LIMIT #{limit}")
    List<TaskState> findClaimable(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /**
     * 扫描租约已过期的 RUNNING 任务。
     *
     * <p>这些任务的执行者很可能已经崩溃或卡死。Dispatcher 据此把它们回收为 READY 重新调度。</p>
     *
     * @param now 当前时间
     * @param limit 返回条数上限
     * @return 租约已过期的运行中任务
     */
    @Select("SELECT * FROM task_snapshot WHERE status = 'RUNNING' "
            + "AND lease_expires_at IS NOT NULL AND lease_expires_at < #{now} LIMIT #{limit}")
    List<TaskState> findExpiredRunning(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /**
     * 原子回收一个租约过期的任务。
     *
     * <p>只有当任务仍是 RUNNING 且租约确实过期时才回收（返回 1），避免误回收正在正常执行的任务。</p>
     *
     * @param taskId 任务 ID
     * @param now 当前时间
     * @return 受影响行数：1 表示回收成功
     */
    @Update("UPDATE task_snapshot SET status = 'READY', current_step = 'READY', "
            + "claimed_by = NULL, lease_expires_at = NULL, updated_at = #{now} "
            + "WHERE task_id = #{taskId} AND status = 'RUNNING' "
            + "AND lease_expires_at IS NOT NULL AND lease_expires_at < #{now}")
    int reclaim(@Param("taskId") String taskId, @Param("now") LocalDateTime now);
}
