package com.personaos.orchestration;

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
 * 任务的持久化执行计划（一个任务至多一份）。
 *
 * <p>与 {@code task_checkpoint} 的分工：checkpoint 是"执行到哪了"的断点流水，
 * plan 是"要做什么"的预先声明。计划的聚合状态由步骤状态推导，
 * 终态由 {@link PlanStore} 统一写入。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("task_plan")
public class TaskPlan {

    /** 计划来源：静态模板。 */
    public static final String SOURCE_STATIC = "STATIC";
    /** 计划来源：程序性记忆召回（二期接入）。 */
    public static final String SOURCE_PROCEDURAL_MEMORY = "PROCEDURAL_MEMORY";

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DONE = "DONE";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("task_id")
    private String taskId;

    @TableField("plan_source")
    private String planSource;

    @TableField("status")
    private String status;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
