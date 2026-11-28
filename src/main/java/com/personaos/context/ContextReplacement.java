package com.personaos.context;

/**
 * 表示某个上下文片段被压缩后的稳定替换结果。
 *
 * <p>新增这个模型是为了支撑跨轮 replacement cache。只要 {@code partId}、
 * {@code contentHash} 和压缩策略版本不变，下一轮就可以复用同一个替换文本，
 * 避免同一段历史每轮被压成不同样子，进而降低 prompt cache 命中率。</p>
 *
 * <p>后续持久化到 Redis/PostgreSQL 时，可直接把这些字段映射为缓存表字段。</p>
 *
 * @param partId 原始上下文片段 ID
 * @param contentHash 原始上下文片段内容哈希
 * @param tier 生成该替换结果时所处的水位线层级
 * @param replacementType 替换类型，例如裁剪、占位或摘要
 * @param replacementText 最终放回 prompt 的替换文本
 * @param originalRef 原始证据引用，用于审计和回查
 * @param tokensBefore 替换前估算 token 数
 * @param tokensAfter 替换后估算 token 数
 */
public record ContextReplacement(
        String partId,
        String contentHash,
        CompressionTier tier,
        ReplacementType replacementType,
        String replacementText,
        String originalRef,
        int tokensBefore,
        int tokensAfter
) {
}
