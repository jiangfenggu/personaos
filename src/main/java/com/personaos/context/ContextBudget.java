package com.personaos.context;

/**
 * 定义一次上下文优化使用的预算和水位线配置。
 *
 * <p>新增这个模型是为了把四级水位线、目标压缩比例、用户消息保护预算和裁剪长度
 * 从算法里抽出来。当前第一轮在代码中通过 {@link #defaults(int)} 构造，后续可以把这些
 * 字段映射到 {@code personaos.context.*} 配置项。</p>
 *
 * @param maxTokens 本次模型调用允许的最大上下文 token 预算
 * @param targetRatio 触发压缩后希望降到的目标比例，例如 0.85 表示压到 {@code maxTokens * 0.85}
 * @param tier1Ratio Tier 1 水位线，达到后允许裁剪长工具输出等可压缩内容
 * @param tier2Ratio Tier 2 水位线，达到后允许把旧 normal/compressible 片段替换为占位文本
 * @param tier3Ratio Tier 3 水位线，达到后允许对保护窗口外的旧 delta 做增量摘要
 * @param protectedRecentTokens 最近上下文保护预算，摘要时从尾部保留这部分内容
 * @param protectedUserTokens 历史用户消息保护预算，未超过前不替换 {@link ProtectionLevel#BUDGETED}
 * @param snipHeadChars Tier 1 裁剪时保留的开头字符数
 * @param snipTailChars Tier 1 裁剪时保留的结尾字符数
 * @param policyVersion 压缩策略版本，策略变化时用于让 replacement cache 自动失效
 */
public record ContextBudget(
        int maxTokens,
        double targetRatio,
        double tier1Ratio,
        double tier2Ratio,
        double tier3Ratio,
        int protectedRecentTokens,
        int protectedUserTokens,
        int snipHeadChars,
        int snipTailChars,
        String policyVersion
) {
    /**
     * 规范化预算字段。
     *
     * <p>这里设置保底值，是为了让测试、灰度接入或配置缺失时仍然有可预测行为，
     * 不会因为 0 或非法比例导致优化器误删上下文。</p>
     */
    public ContextBudget {
        maxTokens = maxTokens <= 0 ? 8_000 : maxTokens;
        targetRatio = normalizeRatio(targetRatio, 0.85);
        tier1Ratio = normalizeRatio(tier1Ratio, 0.60);
        tier2Ratio = normalizeRatio(tier2Ratio, 0.80);
        tier3Ratio = normalizeRatio(tier3Ratio, 0.95);
        protectedRecentTokens = Math.max(0, protectedRecentTokens);
        protectedUserTokens = Math.max(0, protectedUserTokens);
        snipHeadChars = Math.max(0, snipHeadChars);
        snipTailChars = Math.max(0, snipTailChars);
        policyVersion = policyVersion == null || policyVersion.isBlank() ? "v1" : policyVersion;
    }

    /**
     * 构造默认预算。
     *
     * <p>当前 social agent 接入使用这个方法，后续接 Spring 配置后可以替换为配置对象。
     * 默认水位线对应设计文档中的 60%、80%、95%。</p>
     *
     * @param maxTokens 最大上下文 token 预算
     * @return 默认上下文预算
     */
    public static ContextBudget defaults(int maxTokens) {
        return new ContextBudget(maxTokens, 0.85, 0.60, 0.80, 0.95, 8_000, 20_000, 1_200, 800, "v1");
    }

    /**
     * 计算压缩后的目标 token 数。
     *
     * <p>进入 Tier 1 及以上后，优化器会尽量把上下文压到这个值以下，而不是只压到
     * {@code maxTokens} 边缘，从而给模型输出、工具调用和 token 估算误差留出余量。</p>
     *
     * @return 目标 token 数
     */
    public int targetTokens() {
        return Math.max(1, (int) Math.floor(maxTokens * targetRatio));
    }

    /**
     * 规范化比例配置。
     *
     * @param value 输入比例
     * @param fallback 非法输入时使用的默认值
     * @return 可用比例，范围为 {@code (0, 1]}
     */
    private static double normalizeRatio(double value, double fallback) {
        if (Double.isNaN(value) || value <= 0 || value > 1) {
            return fallback;
        }
        return value;
    }
}
