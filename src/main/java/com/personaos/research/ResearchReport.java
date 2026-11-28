package com.personaos.research;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 研究 Agent 生成的每日复盘报告。
 *
 * <p>本阶段的"研究"= 对系统内部运行事实的只读聚合，不调用 AI、不访问外部网络，
 * 因此完全符合 L1 只读、零审批的定位。外部信息感知（网页/热点/知识图谱）是后续层。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("research_report")
public class ResearchReport {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 被复盘的日期。 */
    @TableField("report_date")
    private LocalDate reportDate;

    /** 复盘时间窗口开始。 */
    @TableField("window_from")
    private LocalDateTime windowFrom;

    /** 复盘时间窗口结束。 */
    @TableField("window_to")
    private LocalDateTime windowTo;

    /** 中立风格的每日复盘正文（Markdown）。 */
    @TableField("summary")
    private String summary;

    /** 窗口内失败任务数。 */
    @TableField("failed_task_count")
    private Integer failedTaskCount;

    /** 截止窗口结束仍卡在审批的过期草稿数。 */
    @TableField("pending_draft_count")
    private Integer pendingDraftCount;

    /** 窗口内被拒绝的草稿数。 */
    @TableField("rejected_draft_count")
    private Integer rejectedDraftCount;

    /** 窗口内消息网关发送失败数。 */
    @TableField("gateway_failure_count")
    private Integer gatewayFailureCount;

    /** 窗口内长期记忆召回次数。 */
    @TableField("recall_count")
    private Integer recallCount;

    /** 报告生成时间。 */
    @TableField("created_at")
    private LocalDateTime createdAt;
}
