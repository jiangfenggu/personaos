package com.personaos.context;

/**
 * 本轮上下文优化触发的最高水位线。
 *
 * <p>新增这个枚举是为了让优化结果可观测：日志、测试和未来 {@code CONTEXT_OPTIMIZED}
 * 事件都可以记录本轮到底是未压缩、裁剪、替换还是摘要。</p>
 */
public enum CompressionTier {
    /** 低于 60% 水位，不需要压缩。 */
    TIER_0,
    /** 达到 60% 水位，允许裁剪可压缩长片段。 */
    TIER_1,
    /** 达到 80% 水位，允许占位替换旧片段。 */
    TIER_2,
    /** 达到 95% 水位，允许增量摘要旧 delta。 */
    TIER_3
}
