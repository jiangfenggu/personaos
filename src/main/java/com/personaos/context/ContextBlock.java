package com.personaos.context;

import org.springframework.util.StringUtils;

import java.util.Map;

/**
 * 旧版上下文块模型。
 *
 * <p>这个模型原本用于 {@link ContextAssembler#assemble(java.util.List)} 直接拼接 prompt。
 * 新增上下文压缩能力后，它仍然保留旧行为，同时可以通过
 * {@link ContextAssembler#assembleParts(java.util.List)} 适配为 {@link ContextPart}。
 * 这样做是为了兼容现有 social 链路，不要求所有调用方一次性迁移到新模型。</p>
 *
 * @param type 旧上下文块类型，例如 {@code environment}、{@code conversation_history}、{@code long_term_memory}
 * @param title 渲染到 prompt 中的标题
 * @param content 块正文
 * @param priority 排序优先级，数值越小越靠前
 * @param maxChars 单块最大字符数，旧字符串拼接路径会按这个值截断
 * @param metadata 附加元数据；新增压缩适配会优先读取其中的 {@code partId}
 */
public record ContextBlock(
        String type,
        String title,
        String content,
        int priority,
        int maxChars,
        Map<String, String> metadata
) {
    /**
     * 规范化旧上下文块字段。
     */
    public ContextBlock {
        type = StringUtils.hasText(type) ? type : "general";
        title = StringUtils.hasText(title) ? title : type;
        content = content == null ? "" : content;
        priority = Math.max(0, priority);
        maxChars = maxChars <= 0 ? 2000 : maxChars;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    /**
     * 构造不带 metadata 的上下文块。
     *
     * <p>现有调用方大多使用这个工厂方法；如果后续需要稳定跨轮 partId，应使用完整构造器并
     * 在 metadata 中传入 {@code partId}。</p>
     *
     * @param type 块类型
     * @param title 块标题
     * @param content 块内容
     * @param priority 排序优先级
     * @param maxChars 单块最大字符数
     * @return 上下文块
     */
    public static ContextBlock of(String type, String title, String content, int priority, int maxChars) {
        return new ContextBlock(type, title, content, priority, maxChars, Map.of());
    }
}
