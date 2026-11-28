package com.personaos.orchestration;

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
 * 计划中的一个步骤。一期按 {@code step_order} 线性执行。
 *
 * <p>状态机：PENDING → RUNNING → DONE/FAILED；RUNNING → SUSPENDED（审批门挂起）；
 * FAILED 且重试预算未耗尽时可回 PENDING。所有状态变更必须经 {@link PlanStore}
 * 的条件 UPDATE，禁止直接 updateById 改状态。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "task_plan_step", autoResultMap = true)
public class TaskPlanStep {

    /** 步骤类型：调用 AI 路由生成文本。 */
    public static final String TYPE_AI_CALL = "AI_CALL";
    /** 步骤类型：经 McpToolService（含 ToolGuard）调用工具。 */
    public static final String TYPE_TOOL_CALL = "TOOL_CALL";
    /** 步骤类型：审批门——发起审批后挂起，等决策事件回流。 */
    public static final String TYPE_APPROVAL_GATE = "APPROVAL_GATE";
    /** 步骤类型：进程内业务逻辑（无外部副作用或副作用自幂等）。 */
    public static final String TYPE_INTERNAL = "INTERNAL";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_SUSPENDED = "SUSPENDED";
    public static final String STATUS_DONE = "DONE";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_SKIPPED = "SKIPPED";

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("plan_id")
    private Long planId;

    @TableField("step_order")
    private Integer stepOrder;

    /** 与 task_checkpoint.step_key 同名对齐，便于两套记录互查。 */
    @TableField("step_key")
    private String stepKey;

    @TableField("step_type")
    private String stepType;

    /** 步骤输入：模板参数 + 上一步输出注入（key = "prev"）。 */
    @TableField(value = "input_json", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> inputJson;

    /** 步骤完成后回填的输出，供下一步消费。 */
    @TableField(value = "output_json", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> outputJson;

    @TableField("status")
    private String status;

    @TableField("retry_count")
    private Integer retryCount;

    @TableField("max_retries")
    private Integer maxRetries;

    /** APPROVAL_GATE 挂起时关联的 pending_tool_call.id 或 draft_id。 */
    @TableField("pending_ref")
    private String pendingRef;

    @TableField("error_message")
    private String errorMessage;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
