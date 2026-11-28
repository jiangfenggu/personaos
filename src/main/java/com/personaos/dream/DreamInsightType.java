package com.personaos.dream;

/**
 * 做梦机制支持的洞察分类。
 *
 * <p>枚举名会直接写入 {@code dream_insight.insight_type}，同时作为
 * {@code GET /api/dream/insights?insightType=...} 的过滤值。新增类型时需要同步检查
 * {@link DreamEngine} 是否生成该类型，以及前端/运营侧是否能展示对应含义。</p>
 */
public enum DreamInsightType {
    /**
     * 同一 Agent 在梦境窗口内多次任务失败，通常指向输入质量、外部依赖或重试策略问题。
     */
    TASK_FAILURE_PATTERN,

    /**
     * 草稿超过审批截止时间仍处于待审批状态，通常需要提醒用户或执行过期补偿。
     */
    DRAFT_APPROVAL_STUCK,

    /**
     * 同一渠道和联系人多次拒绝草稿，通常需要复查联系人画像、语气偏好或回复边界。
     */
    DRAFT_REJECTION_PATTERN,

    /**
     * 同一消息网关多次发送失败，通常需要检查网关健康、凭据或重试策略。
     */
    GATEWAY_FAILURE_PATTERN,

    /**
     * 长期记忆召回多次为空，通常说明画像覆盖、记忆入库或召回条件存在缺口。
     */
    RECALL_GAP,

    /**
     * 同一 Agent 在梦境窗口内多次任务成功，说明其执行路径稳定，值得沉淀为可复用经验（SOP 候选）。
     *
     * <p>这是做梦机制"从成功经验中反刍"的入口：不只从失败学，也从重复成功里提炼假设规则候选，
     * 交主人确认后可提升为程序记忆或认知规则。</p>
     */
    TASK_SUCCESS_PATTERN
}
