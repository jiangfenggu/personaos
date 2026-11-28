package com.personaos.security.tool;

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
 * 工具调用审计记录。
 *
 * <p>每一次工具裁决都落一行。系统说明要求"所有操作完整日志可追溯"；这张表是
 * 接入 MCP / 执行 Agent 后所有动作的事实源。outcome 在执行结束后回填。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("tool_call_audit")
public class ToolCallAudit {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("tool_name")
    private String toolName;

    @TableField("task_id")
    private String taskId;

    @TableField("agent_name")
    private String agentName;

    @TableField("args_summary")
    private String argsSummary;

    /** 评定风险等级（RiskLevel 名称）。 */
    @TableField("risk")
    private String risk;

    /** 裁决结果（ToolDecision 名称）。 */
    @TableField("decision")
    private String decision;

    /** 执行结果，执行结束后回填，可为空。 */
    @TableField("outcome")
    private String outcome;

    @TableField("created_at")
    private LocalDateTime createdAt;
}
