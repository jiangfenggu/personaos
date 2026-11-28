package com.personaos.mcp;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 一条等待主人审批的工具调用。
 *
 * <p>ToolGuard 把工具裁决为 REQUIRE_APPROVAL 后写入。主人批准则执行、拒绝则作废， 状态与执行结果都留痕，满足"所有操作完整日志可追溯"。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("pending_tool_call")
public class PendingToolCall {
  /** 动态计划发起时绑定节点；计划结束或节点过期后不能批准遗留外部写。 */
  private Long planStepId;

  @TableId(value = "id", type = IdType.AUTO)
  private Long id;

  @TableField("tool_name")
  private String toolName;

  @TableField("arguments")
  private String argumentsJson;

  @TableField("task_id")
  private String taskId;

  @TableField("agent_name")
  private String agentName;

  /** 评定风险等级（RiskLevel 名称）。 */
  @TableField("risk")
  private String risk;

  /** 对应 tool_call_audit.id，用于审批结束后回填原始裁决审计。 */
  @TableField("audit_id")
  private Long auditId;

  /** PENDING/PREPARING/EXECUTING/UNCERTAIN/EXECUTED/FAILED/REJECTED。 */
  @TableField("status")
  private String status;

  /** 执行后回填的结果内容。 */
  @TableField("result_content")
  private String resultContent;

  /** 调用方作用域与稳定步骤标识的摘要，同一步重试复用同一审批记录。 */
  @TableField("request_key")
  private String requestKey;

  /** 每次审批执行的唯一标识，过期线程与旧核对请求不得覆盖新尝试。 */
  @TableField("execution_token")
  private String executionToken;

  /** PREPARING/EXECUTING 的到期时间；超过后不能继续外发或提交成功。 */
  @TableField("execution_deadline")
  private LocalDateTime executionDeadline;

  /** 终态结果尚未成功发布；进程退出后由定时任务继续投递。 */
  @TableField("event_pending")
  private boolean eventPending;

  /** 最新状态原因或主人核对依据，完整变更历史在 tool_approval_transition。 */
  @TableField("decision_note")
  private String decisionNote;

  @TableField("created_at")
  private LocalDateTime createdAt;

  @TableField("decided_at")
  private LocalDateTime decidedAt;
}
