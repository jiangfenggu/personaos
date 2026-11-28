package com.personaos.context;

import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

/**
 * 表示一次模型调用中可独立预算、保护、压缩和审计的上下文片段。
 *
 * <p>新增这个模型是为了把原来单一字符串形式的上下文拆成结构化单元。调用方可以通过
 * {@link ContextAssembler#assembleParts(java.util.List)} 从旧的 {@link ContextBlock}
 * 适配得到它，也可以在后续任务、工具调用、长期记忆召回中直接生产它。
 * {@link ContextOptimizer} 会根据这些字段判断哪些内容必须保留、哪些内容可以裁剪、
 * 哪些内容可以替换成摘要或占位文本。</p>
 *
 * <p>使用方式：</p>
 * <pre>{@code
 * ContextPart part = ContextPart.of(
 *         "chat:123",
 *         ContextPartKind.USER_MESSAGE,
 *         "用户原始问题",
 *         ProtectionLevel.STRICT,
 *         Compressibility.NONE
 * );
 * }</pre>
 *
 * @param partId 跨轮稳定的片段 ID，例如 {@code chat:{messageId}} 或 {@code memory:{memoryId}}
 * @param role 片段在 prompt 中的逻辑角色，当前主要使用 {@code context}，后续可扩展为 system/user/tool
 * @param kind 片段类型，用于区分用户消息、工具输出、记忆块、任务状态等
 * @param content 最终会进入 prompt 或被压缩器处理的片段内容
 * @param protectionLevel 保护等级，决定是否允许裁剪、替换或摘要
 * @param compressibility 可压缩方式，决定优先使用 snip、replace 还是 summarize
 * @param originalRef 原始证据引用，压缩后仍用于审计和回查
 * @param contentHash 内容哈希，和 {@code partId} 一起决定跨轮缓存是否可复用
 * @param estimatedTokens 本地估算 token 数，用于水位线和预算计算
 * @param metadata 调用方保留的附加元数据，例如 channel、messageId、taskId
 */
public record ContextPart(
        String partId,
        String role,
        ContextPartKind kind,
        String content,
        ProtectionLevel protectionLevel,
        Compressibility compressibility,
        String originalRef,
        String contentHash,
        int estimatedTokens,
        Map<String, String> metadata
) {
    /**
     * 规范化上下文片段字段，并在调用方未提供时生成安全默认值。
     *
     * <p>这里集中处理默认值，是为了让上游适配器可以渐进迁移：旧代码只需要给出
     * ID、类型和内容，优化器仍然能拿到稳定的 hash、token 估算和空 metadata。</p>
     */
    public ContextPart {
        partId = StringUtils.hasText(partId) ? partId : "part:" + sha256(content == null ? "" : content);
        role = StringUtils.hasText(role) ? role : "context";
        kind = kind == null ? ContextPartKind.GENERAL : kind;
        content = content == null ? "" : content;
        protectionLevel = protectionLevel == null ? ProtectionLevel.NORMAL : protectionLevel;
        compressibility = compressibility == null ? Compressibility.NONE : compressibility;
        originalRef = StringUtils.hasText(originalRef) ? originalRef : partId;
        contentHash = StringUtils.hasText(contentHash) ? contentHash : sha256(content);
        estimatedTokens = estimatedTokens > 0 ? estimatedTokens : estimateTokens(content);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    /**
     * 构造一个常用上下文片段。
     *
     * <p>测试和简单调用方可以直接用这个工厂方法；生产链路中如果有原始证据 ID、
     * 精确 token 估算或额外 metadata，应优先使用完整 record 构造器。</p>
     *
     * @param partId 跨轮稳定的片段 ID
     * @param kind 片段类型
     * @param content 片段内容
     * @param protectionLevel 保护等级
     * @param compressibility 可压缩方式
     * @return 已补齐默认 role、hash、token 估算和 metadata 的上下文片段
     */
    public static ContextPart of(
            String partId,
            ContextPartKind kind,
            String content,
            ProtectionLevel protectionLevel,
            Compressibility compressibility
    ) {
        return new ContextPart(partId, "context", kind, content, protectionLevel, compressibility, partId, null, 0, Map.of());
    }

    /**
     * 复制当前片段并替换内容。
     *
     * <p>{@link ContextOptimizer} 在 snip 或 placeholder 阶段使用它生成新的片段。
     * 这样可以保留原来的 {@code partId}、类型、保护等级和原始引用，只让内容和
     * 内容 hash 随压缩结果变化。</p>
     *
     * @param newContent 替换后的内容
     * @return 内容已替换的新片段
     */
    public ContextPart withContent(String newContent) {
        return new ContextPart(partId, role, kind, newContent, protectionLevel, compressibility, originalRef, null, 0, metadata);
    }

    /**
     * 把当前片段转换成摘要片段。
     *
     * <p>Tier 3 增量摘要会把一批旧片段折叠成一个 summary part。这个方法用于保留
     * 原始引用链路，同时把类型标为 {@link ContextPartKind#SUMMARY_BLOCK}，便于后续轮次
     * 识别它已经是摘要，不再重复摘要。</p>
     *
     * @param newPartId 摘要片段的新 ID
     * @param newContent 摘要文本
     * @return 摘要片段
     */
    public ContextPart asSummary(String newPartId, String newContent) {
        return new ContextPart(newPartId, "context", ContextPartKind.SUMMARY_BLOCK, newContent,
                ProtectionLevel.NORMAL, Compressibility.REPLACE, originalRef, null, 0, metadata);
    }

    /**
     * 使用本地近似规则估算 token 数。
     *
     * <p>第一轮实现不绑定具体 provider tokenizer，避免把压缩核心和某个模型 SDK
     * 耦合。这里用字符数除以 4 的保守估算驱动水位线；后续可以在调用层替换为更精确
     * 的 tokenizer 结果并传入 {@code estimatedTokens} 字段。</p>
     *
     * @param text 待估算文本
     * @return 估算 token 数，空文本返回 0
     */
    public static int estimateTokens(String text) {
        if (!StringUtils.hasText(text)) {
            return 0;
        }
        return Math.max(1, (int) Math.ceil(text.length() / 4.0));
    }

    /**
     * 计算内容哈希。
     *
     * <p>这个 hash 用于 replacement cache。只要内容变化，缓存 key 就会变化，
     * 避免复用旧压缩结果。</p>
     *
     * @param text 待哈希文本
     * @return SHA-256 十六进制字符串
     */
    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
