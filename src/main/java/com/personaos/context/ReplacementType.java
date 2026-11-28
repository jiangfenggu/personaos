package com.personaos.context;

/**
 * replacement cache 中记录的替换结果类型。
 *
 * <p>新增这个枚举是为了让同一个缓存表可以区分“头尾裁剪”“占位替换”和“摘要折叠”，
 * 便于后续审计和控制台展示。</p>
 */
public enum ReplacementType {
    /** 头尾保留、中间省略的裁剪结果。 */
    SNIP,
    /** 只保留引用和原因的占位结果。 */
    PLACEHOLDER,
    /** 多个旧片段折叠后的摘要结果。 */
    SUMMARY
}
