package com.personaos.context;

/**
 * 上下文片段允许采用的压缩方式。
 *
 * <p>新增这个枚举是为了避免只靠类型推断压缩策略。比如同样是记忆块，有的可以摘要，
 * 有的只允许替换成引用；调用方可以通过这个字段显式控制。</p>
 */
public enum Compressibility {
    /** 不允许压缩。 */
    NONE,
    /** 允许保留头尾并裁剪中间内容。 */
    SNIP,
    /** 允许替换为稳定占位文本。 */
    REPLACE,
    /** 允许参与 Tier 3 增量摘要。 */
    SUMMARIZE
}
