package com.personaos.context;

import java.util.List;

/**
 * 表示一次上下文优化的最终结果和审计指标。
 *
 * <p>新增这个模型是为了让调用方不仅拿到最终 prompt，还能看到本轮压缩做了什么。
 * 目前 {@code SocialMessageHandler} 会使用 {@link #prompt()} 生成 system prompt，并把
 * token 与 replacement 指标写入日志；后续可以把这些字段落到 {@code task_event} 的
 * {@code CONTEXT_OPTIMIZED} 事件中。</p>
 *
 * @param parts 优化后的结构化上下文片段列表
 * @param prompt 优化后渲染出来、可直接注入 persona system prompt 的文本
 * @param tier 本轮根据压缩前 token 判断出的最高水位线
 * @param tokensBefore 优化前估算 token 数
 * @param tokensAfter 优化后估算 token 数
 * @param replacementCount 本轮生成或复用的 replacement 数量
 * @param cacheHitCount 本轮命中跨轮 replacement cache 的次数
 * @param summarizedPartIds 本轮被摘要折叠的原始 part ID 列表
 * @param protectedPartIds 本轮识别为用户或安全保护对象的 part ID 列表
 */
public record OptimizedContext(
        List<ContextPart> parts,
        String prompt,
        CompressionTier tier,
        int tokensBefore,
        int tokensAfter,
        int replacementCount,
        int cacheHitCount,
        List<String> summarizedPartIds,
        List<String> protectedPartIds
) {
    /**
     * 规范化结果字段，避免调用方处理 null。
     */
    public OptimizedContext {
        parts = parts == null ? List.of() : List.copyOf(parts);
        prompt = prompt == null ? "" : prompt;
        summarizedPartIds = summarizedPartIds == null ? List.of() : List.copyOf(summarizedPartIds);
        protectedPartIds = protectedPartIds == null ? List.of() : List.copyOf(protectedPartIds);
    }
}
