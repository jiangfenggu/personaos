package com.personaos.context;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
/**
 * 上下文组装器。
 *
 * <p>把环境、对话历史、长期记忆等 {@link ContextBlock} 按优先级渲染并裁剪到字符预算内，
 * 同时提供到新版 {@link ContextPart} 的适配与社交场景默认 block 构建。</p>
 */

@Component
public class ContextAssembler {

    private static final int DEFAULT_MAX_CHARS = 8_000;
    /**
     * 使用默认最大字符数组装上下文文本。
     *
     * @param blocks 上下文块列表
     * @return 组装后的 prompt 文本
     */

    public String assemble(List<ContextBlock> blocks) {
        return assemble(blocks, DEFAULT_MAX_CHARS);
    }
    /**
     * 按优先级组装上下文，并裁剪到指定字符预算。
     *
     * <p>空列表或非法预算返回空串；单块超预算时尽量截断保留前缀。</p>
     *
     * @param blocks 上下文块列表
     * @param maxChars 最大字符数
     * @return 组装后的 prompt 文本
     */

    public String assemble(List<ContextBlock> blocks, int maxChars) {
        if (blocks == null || blocks.isEmpty() || maxChars <= 0) {
            return "";
        }

        StringBuilder builder = new StringBuilder();
        List<ContextBlock> sorted = blocks.stream()
                .filter(block -> block != null && StringUtils.hasText(block.content()))
                .sorted(Comparator.comparingInt(ContextBlock::priority))
                .toList();

        for (ContextBlock block : sorted) {
            String rendered = render(block);
            if (rendered.isBlank()) {
                continue;
            }
            if (builder.length() + rendered.length() + 2 > maxChars) {
                int remaining = maxChars - builder.length() - 2;
                if (remaining <= 32) {
                    break;
                }
                rendered = rendered.substring(0, Math.min(rendered.length(), remaining)).trim();
            }
            if (!builder.isEmpty()) {
                builder.append("\n\n");
            }
            builder.append(rendered);
            if (builder.length() >= maxChars) {
                break;
            }
        }
        return builder.toString();
    }
    /**
     * 构建社交回复场景的默认上下文块列表。
     *
     * <p>固定包含环境感知与最近对话；若无长期记忆则放入占位块，避免模型侧缺段。</p>
     *
     * @param env 环境信息键值
     * @param history 最近对话文本
     * @param memoryBlocks 长期记忆块，可为空
     * @return 带优先级的上下文块列表
     */

    public List<ContextBlock> socialBlocks(Map<String, Object> env, String history, List<ContextBlock> memoryBlocks) {
        List<ContextBlock> blocks = new java.util.ArrayList<>();
        blocks.add(ContextBlock.of("environment", "当前环境感知", renderEnvironment(env), 10, 1800));
        blocks.add(ContextBlock.of("conversation_history", "最近对话记忆", history, 20, 2600));
        if (memoryBlocks != null) {
            blocks.addAll(memoryBlocks);
        }
        if (memoryBlocks == null || memoryBlocks.isEmpty()) {
            blocks.add(ContextBlock.of("long_term_memory", "长期记忆", "（暂无可用长期记忆）", 30, 1800));
        }
        return blocks;
    }

    /**
     * 把旧的 {@link ContextBlock} 列表适配成新的 {@link ContextPart} 列表。
     *
     * <p>新增这个方法是为了让上下文压缩能力可以渐进接入现有代码。原来的 social 链路已经
     * 通过 {@code socialBlocks(...)} 生成 {@code ContextBlock}，如果直接重写所有调用方风险较高。
     * 这个方法先保持原有 block 生成逻辑不变，再补上 partId、类型、保护等级和可压缩方式，
     * 供 {@link ContextOptimizer} 使用。</p>
     *
     * <p>当前使用位置：{@code SocialMessageHandler.processAndGenerateDraft} 会先调用
     * {@code socialBlocks(...)}，再调用这个方法，随后把结果交给 {@link ContextOptimizer}。</p>
     *
     * @param blocks 旧上下文块列表
     * @return 按 priority 排序后的结构化上下文片段
     */
    public List<ContextPart> assembleParts(List<ContextBlock> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return List.of();
        }
        AtomicInteger fallbackId = new AtomicInteger();
        return blocks.stream()
                .filter(block -> block != null && StringUtils.hasText(block.content()))
                .sorted(Comparator.comparingInt(ContextBlock::priority))
                .map(block -> toPart(block, fallbackId.incrementAndGet()))
                .toList();
    }

    /**
     * 把结构化上下文片段渲染成 prompt 文本。
     *
     * <p>新增这个方法是为了在测试和后续迁移中复用统一渲染格式。当前生产链路主要使用
     * {@link ContextOptimizer} 返回的 {@link OptimizedContext#prompt()}，但当调用方只需要
     * 把 parts 直接展示或调试时，可以使用这个方法。</p>
     *
     * @param parts 结构化上下文片段
     * @return 可读的 prompt 文本
     */
    public String renderParts(List<ContextPart> parts) {
        if (parts == null || parts.isEmpty()) {
            return "";
        }
        return parts.stream()
                .filter(part -> part != null && StringUtils.hasText(part.content()))
                .map(part -> "### " + part.kind() + " " + part.partId() + " ###\n" + part.content().trim())
                .reduce((left, right) -> left + "\n\n" + right)
                .orElse("");
    }

    /**
     * 把单个旧 block 转为新 part。
     *
     * <p>partId 优先读取 metadata 中的 {@code partId}，这样未来从数据库或任务事件生成 block 时
     * 可以保留稳定 ID；没有 metadata 时用 {@code type:index} 作为过渡 ID。</p>
     *
     * @param block 旧上下文块
     * @param fallbackIndex 缺少 partId 时使用的稳定序号
     * @return 结构化上下文片段
     */
    private ContextPart toPart(ContextBlock block, int fallbackIndex) {
        String partId = block.metadata().getOrDefault("partId", block.type() + ":" + fallbackIndex);
        ContextPartKind kind = kindFor(block.type());
        ProtectionLevel protectionLevel = protectionFor(kind);
        Compressibility compressibility = compressibilityFor(kind);
        String content = render(block);
        return new ContextPart(partId, "context", kind, content, protectionLevel, compressibility, partId, null, 0, block.metadata());
    }

    /**
     * 根据旧 block type 推断新 part 类型。
     *
     * <p>这个方法存在是为了把历史字符串类型集中映射，避免在多个调用方散落 switch。</p>
     *
     * @param type 旧 block 类型
     * @return 新上下文片段类型
     */
    private ContextPartKind kindFor(String type) {
        return switch (type) {
            case "conversation_history" -> ContextPartKind.USER_MESSAGE;
            case "environment" -> ContextPartKind.ENVIRONMENT;
            case "long_term_memory", "memory" -> ContextPartKind.MEMORY_BLOCK;
            default -> ContextPartKind.GENERAL;
        };
    }

    /**
     * 根据片段类型推断默认保护等级。
     *
     * <p>用户历史默认使用 {@link ProtectionLevel#BUDGETED}，是为了继承用户消息保护策略；
     * 任务状态和 policy 默认严格保护；工具输出默认可压缩。</p>
     *
     * @param kind 上下文片段类型
     * @return 默认保护等级
     */
    private ProtectionLevel protectionFor(ContextPartKind kind) {
        return switch (kind) {
            case USER_MESSAGE -> ProtectionLevel.BUDGETED;
            case TASK_STATE, POLICY_BLOCK -> ProtectionLevel.STRICT;
            case TOOL_OUTPUT -> ProtectionLevel.COMPRESSIBLE;
            default -> ProtectionLevel.NORMAL;
        };
    }

    /**
     * 根据片段类型推断默认压缩方式。
     *
     * <p>这个默认值只用于旧 block 适配。后续调用方直接生产 {@link ContextPart} 时，可以根据
     * 更精确的业务语义覆盖它。</p>
     *
     * @param kind 上下文片段类型
     * @return 默认压缩方式
     */
    private Compressibility compressibilityFor(ContextPartKind kind) {
        return switch (kind) {
            case USER_MESSAGE, TASK_STATE, POLICY_BLOCK -> Compressibility.NONE;
            case TOOL_OUTPUT, ENVIRONMENT -> Compressibility.SNIP;
            case ASSISTANT_MESSAGE, MEMORY_BLOCK, GENERAL -> Compressibility.REPLACE;
            case SUMMARY_BLOCK -> Compressibility.SUMMARIZE;
        };
    }
    /**
     * 将单个上下文块渲染为带标题的文本段落，并按块自身 maxChars 截断。
     *
     * @param block 上下文块
     * @return 渲染文本
     */

    private String render(ContextBlock block) {
        String content = block.content().trim();
        if (content.length() > block.maxChars()) {
            content = content.substring(0, block.maxChars()).trim();
        }
        return "### " + block.title() + " ###\n" + content;
    }
    /**
     * 将环境 Map 渲染为可读的 bullet 列表。
     *
     * @param env 环境信息
     * @return 环境描述文本
     */

    private String renderEnvironment(Map<String, Object> env) {
        if (env == null || env.isEmpty()) {
            return "（暂无环境信息）";
        }
        return "- 日期：" + value(env, "date") + "\n"
                + "- 时间：" + value(env, "time") + "（" + value(env, "dayOfWeek") + "，" + value(env, "timezone") + "）\n"
                + "- 地点：" + value(env, "location") + "\n"
                + "- 天气：" + value(env, "weather") + "\n"
                + "- 节假日：" + value(env, "holidayInfo") + "\n"
                + "- 今日新闻：\n" + value(env, "todayNews");
    }
    /**
     * 安全读取环境字段并转为字符串。
     *
     * @param env 环境 Map
     * @param key 字段名
     * @return 字符串值，缺失时为空串
     */

    private String value(Map<String, Object> env, String key) {
        Object value = env.get(key);
        return value == null ? "" : String.valueOf(value);
    }
}
