package com.personaos.cognition;

import lombok.Builder;
import lombok.Data;

/**
 * 决策上下文 — 规则引擎的"事实（Fact）"对象
 *
 * Easy Rules 的核心模型是：Facts（事实）+ Rules（规则）→ Decision（决策）
 * 这个类就是 Facts，把消息的关键属性打平，让规则可以简洁地引用
 */
@Data
@Builder
public class DecisionContext {

    /** 发送者微信ID */
    String fromId;

    /** 发送者名称 */
    String fromName;

    /** 消息内容（小写，方便规则匹配） */
    String contentLower;

    /**
     * 信任级别
     * OWNER    = 你自己
     * FRIEND   = 白名单好友
     * STRANGER = 不在白名单
     */
    String trustLevel;

    /** 是否是群消息 */
    boolean group;

    /** 任务类型 */
    String taskType;

    /**
     * 决策结果 — 规则匹配后写入这里
     * null 表示还没有规则命中
     */
    String decision;   // APPROVE / REJECT / SUSPEND

    /** 决策原因 */
    String reason;

    // ── 便捷判断方法（规则条件里可以用）────────────────────

    /**
     * 是否为主人信任级别。
     *
     * @return 主人返回 {@code true}
     */
    public boolean isOwner()    { return "OWNER".equals(trustLevel); }

    /**
     * 是否为好友信任级别。
     *
     * @return 好友返回 {@code true}
     */
    public boolean isFriend()   { return "FRIEND".equals(trustLevel); }

    /**
     * 是否为陌生人信任级别。
     *
     * @return 陌生人返回 {@code true}
     */
    public boolean isStranger() { return "STRANGER".equals(trustLevel); }

    /**
     * 是否已产生认知裁决结果。
     *
     * @return 已有决策返回 {@code true}
     */
    public boolean hasDecision(){ return decision != null; }

    /**
     * 判断消息正文是否包含指定关键字（子串匹配）。
     *
     * @param keyword 关键字
     * @return 包含返回 {@code true}
     */
    public boolean contentContains(String keyword) {
        return contentLower != null && contentLower.contains(keyword.toLowerCase());
    }
}
