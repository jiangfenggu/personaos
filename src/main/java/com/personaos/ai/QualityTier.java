package com.personaos.ai;

/**
 * 生成质量档位。
 *
 * <p>与 {@link PrivacyLevel} 一起影响 AI 路由：更高档位优先选择能力更强的模型，
 * 更低档位优先成本与延迟。</p>
 */
public enum QualityTier {
    /** 最快、最省，适合分类、摘要等轻任务。 */
    FAST,
    /** 默认均衡档位。 */
    BALANCED,
    /** 高质量，适合长文生成与复杂推理。 */
    HIGH
}
