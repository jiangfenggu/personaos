package com.personaos.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 长期记忆配置。当前承载夜间"记忆进化"参数。
 *
 * <p>进化会改写记忆状态（合并/遗忘），因此默认<b>关闭</b>。它是确定性、保守、可恢复的：
 * 合并只把重复事实标记 SUPERSEDED、遗忘只把低价值旧记忆标记 EXPIRED（软删除，行仍在，可人工恢复），
 * 都不物理删除。召回按 status=ACTIVE 过滤，因此这两种状态都会自动退出召回。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.memory")
public class MemoryProperties {

    private Evolution evolution = new Evolution();

    @Data
    public static class Evolution {
        /** 是否启用夜间记忆进化。默认关闭。 */
        private boolean enabled = false;
        /** 夜间进化 cron。默认每天 04:00（梦境 03:30 之后）。 */
        private String cron = "0 0 4 * * *";
        /** 遗忘阈值：创建超过该天数的低价值记忆才会被遗忘。 */
        private int forgetAfterDays = 30;
        /** 重要性低于该值的记忆才会被遗忘（importance_score）。保留字段，供旧逻辑兼容。 */
        private double minImportance = 0.2;

        /** 精确去重开关（内容完全相同）。 */
        private boolean mergeExact = true;
        /** 相似合并配置。 */
        private MergeSimilar mergeSimilar = new MergeSimilar();
        /** 遗忘（综合保留分）配置。 */
        private Forget forget = new Forget();
        /** 假设规则生成配置。 */
        private ProposeRules proposeRules = new ProposeRules();
    }

    /**
     * 相似合并配置。
     *
     * <p>默认走文本降级（bi-gram Jaccard），不依赖真实向量环境；只有显式开启 use-vector
     * 且当前 embedding provider 不是 placeholder 时才用余弦相似度。</p>
     */
    @Data
    public static class MergeSimilar {
        /** 是否启用相似合并。 */
        private boolean enabled = true;
        /** 相似度阈值，达到或超过才合并。 */
        private double threshold = 0.90;
        /** 是否尝试使用向量相似度；embedding 为 placeholder 时自动回落到文本。 */
        private boolean useVector = false;
        /** 单个主体分组内最多两两比较的条数，避免异常大组拖垮夜间任务。 */
        private int maxComparePerGroup = 200;
    }

    /**
     * 遗忘配置：综合保留分模型。
     *
     * <p>retentionScore = w_imp*importance + w_conf*confidence + w_acc*recency + w_rel*relevance。
     * 低于 forgetThreshold 且创建超过 minAgeDays 才遗忘，做到"遗忘低访问低关联"。</p>
     */
    @Data
    public static class Forget {
        /** 是否启用遗忘。 */
        private boolean enabled = true;
        /** 创建超过该天数才可能被遗忘。 */
        private int minAgeDays = 30;
        /** 保留分低于该阈值才遗忘。 */
        private double forgetThreshold = 0.35;
        /** 重要性权重。 */
        private double weightImportance = 0.35;
        /** 置信度权重。 */
        private double weightConfidence = 0.20;
        /** 访问新近度权重。 */
        private double weightAccess = 0.30;
        /** 关联度（证据数）权重。 */
        private double weightRelevance = 0.15;
        /** 访问新近度衰减半衰期（天）：最近这段时间内被召回过的记忆保留分更高。 */
        private int accessHalfLifeDays = 7;
        /** 关联度饱和的证据条数：证据数达到该值即视为强关联（relevance=1.0）。 */
        private int relevanceSaturationCount = 5;
    }

    /**
     * 假设规则生成配置。
     *
     * <p>只生成候选写入 hypothesis_rule 表，绝不自动生效，需主人确认。</p>
     */
    @Data
    public static class ProposeRules {
        /** 是否启用假设规则生成。 */
        private boolean enabled = true;
        /** 生成候选所需的最小置信度。 */
        private double minConfidence = 0.90;
        /** 生成候选所需的最小证据条数。 */
        private int minSourceCount = 3;
        /** 单轮最多生成的候选数，避免噪声淹没主人。 */
        private int maxPerRun = 20;
    }
}
