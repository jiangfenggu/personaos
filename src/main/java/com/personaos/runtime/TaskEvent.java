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
 * 任务事件日志实体。
 *
 * <p>{@code task_state_transition} 负责记录状态机流转，而本表负责记录更宽泛的事实事件，
 * 例如草稿创建、主人审批、网关发送失败、Worker 运行开始等。它是 append-only 的审计来源，
 * 后续控制台、梦境复盘和失败学习都可以直接读取这些结构化事件。</p>
 *
 * @since 0.0.1
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "task_event", autoResultMap = true)
public class TaskEvent {

    /** 自增主键，用于按写入顺序回放事件。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 事件所属任务 ID。 */
    @TableField("task_id")
    private String taskId;

    /** 事件关联的单次运行 ID；非 Worker 事件可以为空。 */
    @TableField("run_id")
    private UUID runId;

    /** 事件类型，例如 task_running、draft_approved、gateway_send_failed。 */
    @TableField("kind")
    private String kind;

    /**
     * 事件结构化载荷。
     *
     * <p>使用 JSONB 而不是纯文本，是为了后续可以按 channel、requestId、statusCode 等字段查询。</p>
     */
    @TableField(value = "payload", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> payload;

    /** 操作者标识，例如 SYSTEM、WORKER、OWNER、SCHEDULER。 */
    @TableField("operator")
    private String operator;

    /** 事件写入时间。 */
    @TableField("created_at")
    private LocalDateTime createdAt;
}
