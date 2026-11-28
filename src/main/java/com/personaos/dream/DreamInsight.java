package com.personaos.dream;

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
 * 做梦机制生成的持久化洞察记录。
 *
 * <p>本实体映射到 {@code dream_insight} 表，建表脚本是
 * {@code V9__add_dream_insight_table.sql}，V20 增加动作恢复字段。一条 dream insight 是从任务运行、
 * 审批草稿、网关事件、记忆召回日志中离线归纳出来的“待复盘事项”。它只提供建议，
 * 主人批准后仅执行白名单幂等补偿或生成待二次确认的候选，不直接执行外部写。</p>
 *
 * <p>使用位置：</p>
 * <ul>
 *     <li>{@link DreamEngine} 负责创建候选洞察。</li>
 *     <li>{@link DreamInsightService} 负责去重、落库和审核状态更新。</li>
 *     <li>{@link DreamController} 通过 {@code /api/dream} 接口暴露查询和审核能力。</li>
 * </ul>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "dream_insight", autoResultMap = true)
public class DreamInsight {

    /**
     * {@code dream_insight.id}，数据库自增主键。
     *
     * <p>业务代码通常只在审核接口中使用该字段，例如
     * {@code POST /api/dream/insights/{id}/approve} 和
     * {@code POST /api/dream/insights/{id}/reject}。</p>
     */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /**
     * {@code dream_insight.insight_type}，洞察类型。
     *
     * <p>取值来自 {@link DreamInsightType}，用于区分任务失败模式、草稿审批卡住、
     * 草稿拒绝模式、网关失败模式和记忆召回缺口。列表接口可以通过
     * {@code insightType} 参数过滤该字段。</p>
     */
    @TableField("insight_type")
    private String insightType;

    /**
     * {@code dream_insight.source_refs}，生成洞察所依据的源事实引用。
     *
     * <p>该字段以 JSONB 保存可追溯线索，例如 {@code taskIds}、{@code draftIds}、
     * {@code eventIds}、{@code recallLogIds}、{@code from}、{@code to}。排查误报时，
     * 先看这里可以回到原始任务、草稿、事件或记忆召回日志。</p>
     */
    @TableField(value = "source_refs", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> sourceRefs;

    /**
     * {@code dream_insight.summary}，给用户/维护者看的中文复盘摘要。
     *
     * <p>{@link DreamInsightService} 会用 {@code insightType + summary + PENDING_REVIEW}
     * 判断是否已有未处理的重复洞察，因此修改摘要模板会影响去重粒度。</p>
     */
    @TableField("summary")
    private String summary;

    /**
     * {@code dream_insight.proposed_action}，建议采取的后续动作。
     *
     * <p>该字段以 JSONB 保存，只有批准后才交由受限动作执行器处理。
     * 常见结构包括 {@code target}、{@code action} 和目标对象标识。</p>
     */
    @TableField(value = "proposed_action", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> proposedAction;

    /**
     * {@code dream_insight.confidence}，规则置信度。
     *
     * <p>当前由 {@link DreamEngine} 的规则静态给出，范围约定为 {@code 0.0} 到
     * {@code 1.0}。后续接入 LLM 或统计模型时，可以继续复用该字段做排序和展示。</p>
     */
    @TableField("confidence")
    private Double confidence;

    /**
     * {@code dream_insight.review_status}，人工审核状态。
     *
     * <p>取值来自 {@link DreamReviewStatus}。新洞察默认是 {@code PENDING_REVIEW}；
     * 审核结论不可相互覆盖，动作结果在独立字段中记录。</p>
     */
    @TableField("review_status")
    private String reviewStatus;

    /**
     * {@code dream_insight.created_at}，洞察生成时间。
     *
     * <p>列表接口默认按该字段倒序展示，便于先处理最新的夜间复盘结果。</p>
     */
    @TableField("created_at")
    private LocalDateTime createdAt;

    /**
     * {@code dream_insight.reviewed_at}，洞察被批准或拒绝的时间。
     *
     * <p>当 {@link DreamInsightService#approve(Long)} 或
     * {@link DreamInsightService#reject(Long)} 成功时写入。</p>
     */
    @TableField("reviewed_at")
    private LocalDateTime reviewedAt;

    /** 动作生命周期，与人工审核结论分开持久化。 */
    private String actionStatus;
    /** 已保存的业务结果类型，如 CANDIDATE_CREATED。 */
    private String actionOutcome;
    /** 最近动作结果或失败说明，不含凭据。 */
    private String actionDetail;
    /** 幂等补偿影响的条数。 */
    private Integer actionAffected;
    /** 此洞察产生的唯一候选 ID。 */
    private Long actionRuleId;
    /** 每次领取动作生成的新 token，保护结果回填。 */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String actionToken;
    /** 当前尝试的有效期限，过期后可由恢复器重新领取。 */
    private LocalDateTime actionDeadline;
    /** 已领取的尝试次数，用于排障。 */
    private Integer actionAttempts;
}
