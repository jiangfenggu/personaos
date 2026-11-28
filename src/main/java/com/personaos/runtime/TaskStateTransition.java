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
 * 任务状态流转日志。
 *
 * <p>task_snapshot 只保留最新状态，这张表记录每一次状态或步骤变化。
 * 后续做失败复盘、任务恢复、进化引擎反馈回流时，都从这里拿“发生过什么”。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("task_state_transition")
public class TaskStateTransition {

    /** 自增主键，方便按发生顺序排序。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 所属任务 ID。 */
    @TableField("task_id")
    private String taskId;

    /** 流转前状态。首次创建任务时该字段为 null。 */
    @TableField("from_status")
    private TaskStatus fromStatus;

    /** 流转后状态。 */
    @TableField("to_status")
    private TaskStatus toStatus;

    /** 流转后的业务步骤。 */
    @TableField("to_step")
    private TaskStep toStep;

    /** 挂起、失败或人工操作原因。 */
    @TableField("reason")
    private String reason;

    /** 操作者。当前统一写 SYSTEM，后续可扩展为 OWNER、WORKER、SCHEDULER。 */
    @TableField("operator")
    private String operator;

    /** 发生时间。 */
    @TableField("created_at")
    private LocalDateTime createdAt;
}
