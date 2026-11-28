package com.personaos.context;

import org.springframework.util.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 上下文优化器，负责在模型调用前执行水位线压缩。
 *
 * <p>新增这个组件是为了把上下文预算控制从 AI provider 中独立出来。当前由
 * {@code SocialMessageHandler} 在构建 persona system prompt 前调用；后续 owner agent、
 * long task agent 和工具型 agent 都可以复用同一个优化器。</p>
 *
 * <p>核心流程：</p>
 * <pre>{@code
 * List<ContextPart> parts = contextAssembler.assembleParts(blocks);
 * OptimizedContext optimized = contextOptimizer.optimize(ownerId, sessionId, parts, budget);
 * String promptContext = optimized.prompt();
 * }</pre>
 *
 * <p>为什么要新增这个类：原来的 {@link ContextAssembler} 只负责把块拼成字符串，
 * 无法表达用户消息保护、四级水位线、跨轮缓存和摘要状态。这个类专门负责这些策略，
 * 保持 provider 路由和 persona prompt 逻辑简单。</p>
 */
@Component
public class ContextOptimizer {

    /**
     * 默认摘要器。
     *
     * <p>第一轮实现不直接调用外部模型，避免在核心压缩库里引入 provider 依赖。
     * 这个默认实现只生成结构化空摘要和证据引用，用于保证 Tier 3 编排可运行。
     * 后续可以通过构造器注入真正的 LLM summarizer。</p>
     */
    private static final ContextSummarizer DEFAULT_SUMMARIZER = parts -> {
        String refs = parts.stream().map(ContextPart::originalRef).distinct().toList().toString();
        return "{\"progress\":[],\"decisions\":[],\"user_constraints\":[],\"open_todos\":[],\"risks\":[],\"evidence_refs\":" + refs + "}";
    };

    private final ReplacementCacheStore replacementCacheStore;
    private final ContextSummarizer summarizer;

    /**
     * Spring 主构造器。
     *
     * <p>缓存固定用内存实现；摘要器优先注入容器里的 {@link ContextSummarizer} bean
     * （生产环境为调用真实模型的 {@code LlmContextSummarizer}）。当容器里没有该 bean 时
     * （例如精简测试上下文），{@code @Autowired(required = false)} 会注入 null，
     * 此时回落到 {@link #DEFAULT_SUMMARIZER} 确定性空摘要，保证压缩链路始终可运行。</p>
     *
     * @param summarizer 容器里的摘要器 bean，可为空
     */
    @org.springframework.beans.factory.annotation.Autowired
    public ContextOptimizer(@org.springframework.beans.factory.annotation.Autowired(required = false) ContextSummarizer summarizer) {
        this(new InMemoryReplacementCacheStore(), summarizer);
    }

    /**
     * 测试和扩展用构造器。
     *
     * <p>单元测试通过这个构造器注入内存缓存和 fake summarizer；未来持久化缓存、
     * provider-backed summarizer 也通过这里接入。</p>
     *
     * @param replacementCacheStore replacement cache 实现，传 null 时使用内存实现
     * @param summarizer 摘要器实现，传 null 时使用默认摘要器
     */
    public ContextOptimizer(ReplacementCacheStore replacementCacheStore, ContextSummarizer summarizer) {
        this.replacementCacheStore = replacementCacheStore == null ? new InMemoryReplacementCacheStore() : replacementCacheStore;
        this.summarizer = summarizer == null ? DEFAULT_SUMMARIZER : summarizer;
    }

    /**
     * 优化一组上下文片段。
     *
     * <p>这是外部调用的主入口。调用方传入 owner、session、片段列表和预算，优化器会：
     * 先根据压缩前 token 计算最高水位线，再按 Tier 1、Tier 2、Tier 3 的顺序逐步处理，
     * 最后返回结构化结果和可直接注入 prompt 的文本。</p>
     *
     * @param ownerId owner ID，用于隔离 replacement cache
     * @param sessionId 会话 ID，用于让同一会话跨轮复用 replacement
     * @param parts 待优化上下文片段
     * @param budget 本轮上下文预算，传 null 时使用 8000 token 默认预算
     * @return 优化后的上下文和审计指标
     */
    public OptimizedContext optimize(String ownerId, String sessionId, List<ContextPart> parts, ContextBudget budget) {
        List<ContextPart> working = parts == null ? new ArrayList<>() : new ArrayList<>(parts);
        ContextBudget effectiveBudget = budget == null ? ContextBudget.defaults(8_000) : budget;
        int tokensBefore = totalTokens(working);
        CompressionTier tier = tierFor(tokensBefore, effectiveBudget);
        List<String> protectedPartIds = protectedPartIds(working);
        OptimizationStats stats = new OptimizationStats();
        int targetTokens = tier == CompressionTier.TIER_0 ? effectiveBudget.maxTokens() : effectiveBudget.targetTokens();

        if (tier.ordinal() >= CompressionTier.TIER_1.ordinal()) {
            working = snipCompressible(ownerId, sessionId, working, effectiveBudget, stats, targetTokens);
        }
        if (tier.ordinal() >= CompressionTier.TIER_2.ordinal() && totalTokens(working) > targetTokens) {
            working = replaceEligible(ownerId, sessionId, working, effectiveBudget, stats, targetTokens);
        }
        if (tier.ordinal() >= CompressionTier.TIER_3.ordinal() && totalTokens(working) > targetTokens) {
            working = summarizeEligible(ownerId, sessionId, working, effectiveBudget, stats, targetTokens);
        }

        String prompt = renderPrompt(working);
        return new OptimizedContext(
                working,
                prompt,
                tier,
                tokensBefore,
                totalTokens(working),
                stats.replacementCount,
                stats.cacheHitCount,
                stats.summarizedPartIds,
                protectedPartIds
        );
    }
    /**
     * 对可截断的上下文片段执行 snip 压缩，降低 token 占用。
     *
     * @return 压缩后的片段列表
     */

    private List<ContextPart> snipCompressible(
            String ownerId,
            String sessionId,
            List<ContextPart> parts,
            ContextBudget budget,
            OptimizationStats stats,
            int targetTokens
    ) {
        /*
         * Tier 1：优先裁剪 ProtectionLevel.COMPRESSIBLE 的长片段。
         *
         * 这个方法主要处理工具输出、日志和动态环境这类“有价值但不值得完整保留”的内容。
         * 即使第一次裁剪后已经低于目标预算，也至少处理一个候选片段；这样进入 Tier 1
         * 的行为在日志和测试中是可见的，也能提前稳定跨轮 replacement cache。
         */
        List<ContextPart> working = new ArrayList<>(parts);
        boolean changed = false;
        for (int index : candidateIndexes(working, ProtectionLevel.COMPRESSIBLE)) {
            if (changed && totalTokens(working) <= targetTokens) {
                break;
            }
            ContextPart part = working.get(index);
            if (part.compressibility() == Compressibility.NONE || part.content().length() <= budget.snipHeadChars() + budget.snipTailChars() + 32) {
                continue;
            }
            ContextReplacement replacement = cachedOrCreate(ownerId, sessionId, budget, part, CompressionTier.TIER_1, ReplacementType.SNIP,
                    () -> snipReplacement(part, budget), stats);
            working.set(index, part.withContent(replacement.replacementText()));
            changed = true;
        }
        return working;
    }
    /**
     * 对可替换的上下文片段执行占位替换压缩。
     *
     * @return 替换后的片段列表
     */

    private List<ContextPart> replaceEligible(
            String ownerId,
            String sessionId,
            List<ContextPart> parts,
            ContextBudget budget,
            OptimizationStats stats,
            int targetTokens
    ) {
        /*
         * Tier 2：把旧的 normal/compressible 片段替换为稳定占位文本。
         *
         * 这个方法存在的原因是：当裁剪仍然不够时，继续保留旧 assistant 推理或工具输出全文
         * 成本很高，但完全删除会丢失审计线索。占位文本保留 partId 和 originalRef，
         * 既降 token，又能让后续按引用回查原始证据。
         */
        List<ContextPart> working = new ArrayList<>(parts);
        for (int index : replacementCandidateIndexes(working, budget)) {
            if (totalTokens(working) <= targetTokens) {
                break;
            }
            ContextPart part = working.get(index);
            ContextReplacement replacement = cachedOrCreate(ownerId, sessionId, budget, part, CompressionTier.TIER_2, ReplacementType.PLACEHOLDER,
                    () -> placeholderReplacement(part), stats);
            working.set(index, part.withContent(replacement.replacementText()));
        }
        return working;
    }
    /**
     * 对可摘要的上下文片段执行摘要压缩。
     *
     * @return 摘要后的片段列表
     */

    private List<ContextPart> summarizeEligible(
            String ownerId,
            String sessionId,
            List<ContextPart> parts,
            ContextBudget budget,
            OptimizationStats stats,
            int targetTokens
    ) {
        /*
         * Tier 3：摘要保护窗口之外的旧 delta。
         *
         * 这个方法只处理 summaryCandidateIndexes 选出的旧片段，不碰 STRICT，也不碰最近窗口。
         * 它用于长任务或长对话接近上下文极限时，把多个旧片段折叠为一个 SUMMARY_BLOCK。
         */
        List<ContextPart> working = new ArrayList<>(parts);
        List<Integer> eligibleIndexes = summaryCandidateIndexes(working, budget);
        if (eligibleIndexes.isEmpty()) {
            return working;
        }

        List<ContextPart> summaryParts = eligibleIndexes.stream().map(working::get).toList();
        String summary = summarizer.summarize(summaryParts);
        if (!StringUtils.hasText(summary)) {
            return working;
        }

        ContextPart first = summaryParts.get(0);
        String summaryPartId = "summary:" + first.partId() + ":" + summaryParts.size();
        ContextPart summaryPart = first.asSummary(summaryPartId, "[context summary]\n" + summary);
        List<ContextPart> next = new ArrayList<>();
        boolean inserted = false;
        for (int i = 0; i < working.size(); i++) {
            if (eligibleIndexes.contains(i)) {
                if (!inserted) {
                    next.add(summaryPart);
                    inserted = true;
                }
                stats.summarizedPartIds.add(working.get(i).partId());
                continue;
            }
            next.add(working.get(i));
        }

        if (totalTokens(next) > targetTokens) {
            next = replaceEligible(ownerId, sessionId, next, budget, stats, targetTokens);
        }
        stats.replacementCount++;
        return next;
    }
    /**
     * 内部上下文压缩辅助方法。
     */

    private ContextReplacement cachedOrCreate(
            String ownerId,
            String sessionId,
            ContextBudget budget,
            ContextPart part,
            CompressionTier tier,
            ReplacementType type,
            ReplacementTextFactory replacementTextFactory,
            OptimizationStats stats
    ) {
        /*
         * 统一的 replacement cache 读写入口。
         *
         * snip 和 placeholder 都通过这里生成替换结果。先查缓存是为了跨轮稳定：
         * 同一 owner、session、partId、contentHash 和 policyVersion 不变时，直接复用旧文本；
         * 未命中才调用 replacementTextFactory 创建新文本并写入缓存。
         */
        return replacementCacheStore.get(ownerId, sessionId, budget.policyVersion(), part)
                .map(replacement -> {
                    stats.cacheHitCount++;
                    stats.replacementCount++;
                    return replacement;
                })
                .orElseGet(() -> {
                    String text = replacementTextFactory.create();
                    ContextReplacement replacement = new ContextReplacement(
                            part.partId(),
                            part.contentHash(),
                            tier,
                            type,
                            text,
                            part.originalRef(),
                            part.estimatedTokens(),
                            ContextPart.estimateTokens(text)
                    );
                    replacementCacheStore.put(ownerId, sessionId, budget.policyVersion(), replacement);
                    stats.replacementCount++;
                    return replacement;
                });
    }
    /**
     * 执行内部方法 snipReplacement。
     *
     * @param part 参数
     * @param budget 参数
     * @return 返回值
     */

    private String snipReplacement(ContextPart part, ContextBudget budget) {
        /*
         * 生成 Tier 1 裁剪文本。
         *
         * 保留头尾是为了让模型仍能看到开头的上下文说明和结尾的关键结果；
         * 中间用省略标记替代，避免大段日志或工具输出占满预算。
         */
        String content = part.content();
        String head = content.substring(0, Math.min(content.length(), budget.snipHeadChars()));
        String tail = content.substring(Math.max(head.length(), content.length() - budget.snipTailChars()));
        return "[已裁剪 " + part.kind() + "：原始引用=" + part.originalRef() + "，裁剪前字符数=" + content.length() + "]\n"
                + head.trim()
                + "\n...\n"
                + tail.trim();
    }
    /**
     * 执行内部方法 placeholderReplacement。
     *
     * @param part 参数
     * @return 返回值
     */

    private String placeholderReplacement(ContextPart part) {
        /*
         * 生成 Tier 2 占位文本。
         *
         * 占位文本必须稳定、短、带引用。不要在这里加入时间戳或随机内容，否则会破坏跨轮缓存。
         */
        return "[已省略 " + part.kind() + "：part=" + part.partId() + "，原因=上下文预算不足，引用=" + part.originalRef() + "]";
    }
    /**
     * 执行内部方法 candidateIndexes。
     *
     * @param parts 参数
     * @param protectionLevel 参数
     * @return 返回值
     */

    private List<Integer> candidateIndexes(List<ContextPart> parts, ProtectionLevel protectionLevel) {
        /*
         * 按保护等级筛选候选片段，并优先处理 token 更大的片段。
         *
         * 这样可以用最少 replacement 次数获得最大的预算下降，减少 prompt 结构变化。
         */
        List<Integer> indexes = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            if (parts.get(i).protectionLevel() == protectionLevel) {
                indexes.add(i);
            }
        }
        indexes.sort(Comparator.comparingInt((Integer index) -> parts.get(index).estimatedTokens()).reversed());
        return indexes;
    }
    /**
     * 执行内部方法 replacementCandidateIndexes。
     *
     * @param parts 参数
     * @param budget 参数
     * @return 返回值
     */

    private List<Integer> replacementCandidateIndexes(List<ContextPart> parts, ContextBudget budget) {
        /*
         * 选择 Tier 2 可替换片段。
         *
         * STRICT 永远跳过；SUMMARIZE 留给 Tier 3；BUDGETED 只有在历史用户消息预算耗尽后
         * 才会进入候选列表。这是 Codex 风格用户消息保护在当前实现中的核心落点。
         */
        List<Integer> indexes = new ArrayList<>();
        int protectedUserTokens = 0;
        for (int i = 0; i < parts.size(); i++) {
            ContextPart part = parts.get(i);
            if (part.protectionLevel() == ProtectionLevel.STRICT) {
                continue;
            }
            if (part.compressibility() == Compressibility.SUMMARIZE || part.compressibility() == Compressibility.NONE) {
                continue;
            }
            if (part.protectionLevel() == ProtectionLevel.BUDGETED) {
                protectedUserTokens += part.estimatedTokens();
                if (protectedUserTokens <= budget.protectedUserTokens()) {
                    continue;
                }
            }
            if (part.protectionLevel() == ProtectionLevel.NORMAL || part.protectionLevel() == ProtectionLevel.COMPRESSIBLE || part.protectionLevel() == ProtectionLevel.BUDGETED) {
                indexes.add(i);
            }
        }
        indexes.sort(Comparator.comparingInt((Integer index) -> parts.get(index).estimatedTokens()).reversed());
        return indexes;
    }
    /**
     * 执行内部方法 summaryCandidateIndexes。
     *
     * @param parts 参数
     * @param budget 参数
     * @return 返回值
     */

    private List<Integer> summaryCandidateIndexes(List<ContextPart> parts, ContextBudget budget) {
        /*
         * 选择 Tier 3 可摘要片段。
         *
         * 从尾部向前累计 protectedRecentTokens，最近窗口内的内容不摘要；
         * 窗口之外再排除 STRICT 和已经是 SUMMARY_BLOCK 的片段，避免重复摘要和误伤当前意图。
         */
        List<Integer> indexes = new ArrayList<>();
        int protectedRecent = 0;
        for (int i = parts.size() - 1; i >= 0; i--) {
            ContextPart part = parts.get(i);
            protectedRecent += part.estimatedTokens();
            if (protectedRecent <= budget.protectedRecentTokens()) {
                continue;
            }
            if (part.protectionLevel() == ProtectionLevel.STRICT || part.kind() == ContextPartKind.SUMMARY_BLOCK) {
                continue;
            }
            indexes.add(i);
        }
        indexes.sort(Integer::compareTo);
        return indexes;
    }
    /**
     * 执行内部方法 tierFor。
     *
     * @param tokensBefore 参数
     * @param budget 参数
     * @return 返回值
     */

    private CompressionTier tierFor(int tokensBefore, ContextBudget budget) {
        /*
         * 根据压缩前 token 计算最高水位线。
         *
         * 水位线只由优化前状态决定，便于审计：本轮为什么进入 Tier 2/Tier 3 可以直接从
         * tokensBefore 和 maxTokens 推导出来。
         */
        double ratio = tokensBefore / (double) budget.maxTokens();
        if (ratio >= budget.tier3Ratio()) {
            return CompressionTier.TIER_3;
        }
        if (ratio >= budget.tier2Ratio()) {
            return CompressionTier.TIER_2;
        }
        if (ratio >= budget.tier1Ratio()) {
            return CompressionTier.TIER_1;
        }
        return CompressionTier.TIER_0;
    }
    /**
     * 执行内部方法 protectedPartIds。
     *
     * @param parts 参数
     * @return 返回值
     */

    private List<String> protectedPartIds(List<ContextPart> parts) {
        /*
         * 收集本轮识别为保护对象的 partId。
         *
         * 当前用于 OptimizedContext 审计字段；后续写入 task_event 后，可以解释为什么某些
         * 历史用户消息没有被压缩。
         */
        return parts.stream()
                .filter(part -> part.protectionLevel() == ProtectionLevel.STRICT || part.protectionLevel() == ProtectionLevel.BUDGETED)
                .map(ContextPart::partId)
                .toList();
    }
    /**
     * 执行内部方法 totalTokens。
     *
     * @param parts 参数
     * @return 返回值
     */

    private int totalTokens(List<ContextPart> parts) {
        /*
         * 汇总 token 估算。
         *
         * 每次替换后重新计算，是为了让后续 Tier 能基于最新上下文判断是否已经达到目标预算。
         */
        return parts.stream().mapToInt(ContextPart::estimatedTokens).sum();
    }
    /**
     * 渲染为文本（Prompt）。
     *
     * @param parts 参数
     * @return 返回值
     */

    private String renderPrompt(List<ContextPart> parts) {
        /*
         * 把优化后的结构化片段渲染回 prompt 文本。
         *
         * 当前 social handler 仍然需要字符串形式的 complexContext，因此这里保留一个统一渲染点。
         * 后续如果 provider 支持结构化 messages，可以改为直接传 parts。
         */
        return parts.stream()
                .filter(part -> StringUtils.hasText(part.content()))
                .map(part -> "### " + part.kind() + " " + part.partId() + " ###\n" + part.content().trim())
                .reduce((left, right) -> left + "\n\n" + right)
                .orElse("");
    }

    @FunctionalInterface
    private interface ReplacementTextFactory {
        /**
         * 延迟生成替换文本。
         *
         * <p>只有 replacement cache 未命中时才调用，避免重复构造不必要的替换内容。</p>
         *
         * @return 替换文本
         */
        String create();
    }

    /**
     * 本轮优化过程中的可观测指标。
     *
     * <p>这个内部状态只在一次 optimize 调用中存在，用于最后组装 {@link OptimizedContext}。</p>
     */
    private static final class OptimizationStats {
        /** 本轮生成或复用的 replacement 数量。 */
        private int replacementCount;
        /** 本轮命中 replacement cache 的次数。 */
        private int cacheHitCount;
        /** 本轮被摘要的原始 part ID。 */
        private final List<String> summarizedPartIds = new ArrayList<>();
    }
}
