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
import java.util.UUID;

/**
 * 任务单次执行记录。
 *
 * <p>一个任务可能因为重试、审批恢复或未来的 lease 回收被执行多次。{@code task_run}
 * 用一行记录一次尝试，补足 {@code task_snapshot} 只能表达“当前状态”的不足。</p>
 *
 * @since 0.0.1
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "task_run", autoResultMap = true)
public class TaskRun {

    /** 单次运行 ID，使用 UUID 方便跨节点生成。 */
    @TableId(value = "run_id", type = IdType.INPUT)
    private UUID runId;

    /** 任务 ID。 */
    @TableField("task_id")
    private String taskId;

    /** 处理该任务的 Agent 名称；内置主人命令使用 owner-command。 */
    @TableField("agent_name")
    private String agentName;

    /** 第几次尝试，当前由队列 retryCount + 1 得出。 */
    @TableField("attempt")
    private Integer attempt;

    /** run 自身状态，例如 RUNNING、FINISHED。 */
    @TableField("status")
    private String status;

    /** 开始时间。 */
    @TableField("started_at")
    private LocalDateTime startedAt;

    /** 最近心跳时间，后续长任务可以周期性刷新。 */
    @TableField("last_heartbeat_at")
    private LocalDateTime lastHeartbeatAt;

    /** 结束时间；运行中为空。 */
    @TableField("ended_at")
    private LocalDateTime endedAt;

    /** 运行结果，例如 SUCCESS、FAILED、SUSPENDED、REQUEUED。 */
    @TableField("outcome")
    private String outcome;

    /** 结果摘要，通常来自 AgentRunResult.reason。 */
    @TableField("summary")
    private String summary;

    /** 错误信息；成功或挂起时可为空。 */
    @TableField("error_message")
    private String errorMessage;

    /** 结构化元数据，例如 taskType、priority。 */
    @TableField(value = "metadata", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> metadata;
}
