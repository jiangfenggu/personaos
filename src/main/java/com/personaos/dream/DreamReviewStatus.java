package com.personaos.dream;

/**
 * 梦境洞察的人工审核状态。
 *
 * <p>状态值写入 review_status；批准后独立记录受限动作状态，不能把动作失败当成审核拒绝。</p>
 */
public enum DreamReviewStatus {
    /**
     * 新生成但尚未处理的洞察，也是去重逻辑只关注的状态。
     */
    PENDING_REVIEW,

    /**
     * 人工认为洞察有效，创建一次待执行动作。
     */
    APPROVED,

    /**
     * 人工认为洞察无效或暂不处理。当前仅记录状态和审核时间。
     */
    REJECTED,

    /** 升级去重保留的历史重复提醒，不代表人工拒绝。 */
    SUPERSEDED
}
