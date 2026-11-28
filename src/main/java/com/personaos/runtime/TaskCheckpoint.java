package com.personaos.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.personaos.infra.JsonMapTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 长任务业务断点。
 *
 * <p>{@link TaskState} 负责描述任务生命周期，{@code TaskCheckpoint} 负责描述
 * Agent 内部的业务进度。两者分开后，运行时可以统一调度所有任务，而每个 Agent
 * 又能用自己的步骤键保存可恢复状态。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "task_checkpoint", autoResultMap = true)
public class TaskCheckpoint {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("task_id")
    private String taskId;

    @TableField("agent_name")
    private String agentName;

    @TableField("step_key")
    private String stepKey;

    /** 断点状态：DONE/SUSPENDED/FAILED。 */
    @TableField("status")
    private String status;

    /** 步骤结果载荷，使用 JSONB 保存结构化恢复信息。 */
    @TableField(value = "payload", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> payload;

    @TableField("next_step_key")
    private String nextStepKey;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
