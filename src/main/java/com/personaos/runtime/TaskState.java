package com.personaos.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * PostgreSQL 中的任务快照实体。
 *
 * <p>它只保存“某个 taskId 当前最新状态”，不是完整历史。
 * 完整状态变化历史由 task_state_transition 表记录。
 * 这样读取当前状态只需要按主键查 task_snapshot，审计时再查 transition log。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("task_snapshot")
public class TaskState {

    /** 任务唯一 ID（完整 UUID），作为 task_snapshot 主键。 */
    @TableId(value = "task_id", type = IdType.INPUT)
    private String taskId;

    /** 任务类型，例如 SOCIAL_REPLY / OWNER_COMMAND。 */
    @TableField("task_type")
    private String taskType;

    /** 生命周期状态，入库为 QUEUED/RUNNING/SUSPENDED/RESUMED/DONE/FAILED。 */
    @TableField("status")
    private TaskStatus status;

    /** 当前执行步骤，用于判断任务卡在哪个环节。 */
    @TableField("current_step")
    private TaskStep currentStep;

    /** 原始发送人 ID，便于从数据库直接排查任务来源。 */
    @TableField("from_id")
    private String fromId;

    /** 原始发送人昵称。 */
    @TableField("from_name")
    private String fromName;

    /** 触发任务的原始内容。 */
    @TableField("content")
    private String content;

    /** 任务生成的草稿 ID。只有进入 AWAITING_APPROVAL 后才会有值。 */
    @TableField("draft_id")
    private String draftId;

    /** 最近一次错误或挂起原因。成功完成时会清空。 */
    @TableField("error_message")
    private String errorMessage;

    /** 首次创建时间。 */
    @TableField("created_at")
    private LocalDateTime createdAt;

    /** 最近更新时间。 */
    @TableField("updated_at")
    private LocalDateTime updatedAt;

    /** 任务执行载荷 JSON。落库后 Dispatcher 才能脱离 Redis 重建任务并恢复执行。 */
    @TableField("payload")
    private String payload;

    /** 调度优先级：1=最高（即时），5=最低（后台）。 */
    @TableField("priority")
    private Integer priority;

    /** 失败重试次数。Dispatcher 从数据库恢复任务时用它重建 TaskMessage.retryCount。 */
    @TableField("retry_count")
    private Integer retryCount;

    /** 计划执行时间。为空表示立即可执行。 */
    @TableField("scheduled_at")
    private LocalDateTime scheduledAt;

    /** 当前持有租约的执行者标识（worker / dispatcher 实例）。 */
    @TableField("claimed_by")
    private String claimedBy;

    /** 租约到期时间。RUNNING 超过该时间且无心跳，视为执行者已死，可被回收。 */
    @TableField("lease_expires_at")
    private LocalDateTime leaseExpiresAt;

    /** 最近心跳时间。长任务执行中刷新，避免被误回收。 */
    @TableField("last_heartbeat_at")
    private LocalDateTime lastHeartbeatAt;
}
