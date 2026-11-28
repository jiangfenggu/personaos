package com.personaos.memory.longterm.service;

import com.personaos.config.MemoryProperties;
import com.personaos.rag.EmbeddingService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashSet;
import java.util.Set;

/**
 * 记忆相似度计算器。
 *
 * <p>为相似合并提供"两条记忆内容有多像"的判断，两级策略：</p>
 * <ol>
 *   <li><b>文本降级（默认）</b>：规范化后计算 bi-gram Jaccard 系数。对中文短句稳定，
 *       无需分词依赖，在本机默认 placeholder embedding 环境下正常工作。</li>
 *   <li><b>向量（可选）</b>：当 {@code use-vector=true} 且当前 embedding provider 不是
 *       placeholder 时，改用余弦相似度。检测到 placeholder 时自动回落到文本策略，
 *       避免"配了向量但其实是占位向量"导致误判。</li>
 * </ol>
 *
 * <p>该类独立于 {@link MemoryEvolutionService}，是为了让相似度策略可以单独测试和演进，
 * 不把向量/文本分支逻辑塞进进化编排里。</p>
 */
@Slf4j
@Component
public class MemorySimilarityCalculator {

    private static final String PLACEHOLDER = "placeholder";

    private final EmbeddingService embeddingService;
    private final MemoryProperties memoryProperties;
    /**
     * 构造记忆相似度计算器。
     *
     * @param embeddingService 嵌入服务
     */

    public MemorySimilarityCalculator(EmbeddingService embeddingService,
                                      MemoryProperties memoryProperties) {
        this.embeddingService = embeddingService;
        this.memoryProperties = memoryProperties;
    }

    /**
     * 当前生效的相似度策略名，用于写进化审计日志。
     *
     * @return {@code vector} 或 {@code text}
     */
    public String strategy() {
        return shouldUseVector() ? "vector" : "text";
    }

    /**
     * 计算两段记忆内容的相似度，范围 0.0~1.0。
     *
     * @param a 第一段内容
     * @param b 第二段内容
     * @return 相似度；任一为空时返回 0
     */
    public double similarity(String a, String b) {
        if (!StringUtils.hasText(a) || !StringUtils.hasText(b)) {
            return 0.0;
        }
        if (shouldUseVector()) {
            try {
                return cosine(embeddingService.embed(a), embeddingService.embed(b));
            } catch (Exception e) {
                // 向量计算失败不能中断整轮进化：回落到文本策略。
                log.warn("[memory-evolution] vector similarity failed, fallback to text: {}", e.getMessage());
            }
        }
        return biGramJaccard(normalize(a), normalize(b));
    }

    /**
     * 当前是否应使用向量相似度。
     *
     * <p>只有显式开启且 embedding provider 名称不是 placeholder 时才用向量。
     * placeholder 是确定性占位向量，不具备语义，不能用于相似判断。</p>
     */
    boolean shouldUseVector() {
        if (!memoryProperties.getEvolution().getMergeSimilar().isUseVector()) {
            return false;
        }
        try {
            String active = embeddingService.active().name();
            boolean real = active != null && !PLACEHOLDER.equalsIgnoreCase(active);
            if (!real) {
                log.info("[memory-evolution] use-vector requested but active embedding is placeholder, using text similarity");
            }
            return real;
        } catch (Exception e) {
            log.warn("[memory-evolution] embedding provider probe failed, using text similarity: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 规范化文本：去除空白、标点，转小写。中英文统一处理，只保留字母数字和 CJK 字符。
     */
    String normalize(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = Character.toLowerCase(text.charAt(i));
            if (Character.isLetterOrDigit(c)) {
                builder.append(c);
            }
        }
        return builder.toString();
    }

    /**
     * 计算两段已规范化文本的 bi-gram Jaccard 系数。
     *
     * <p>bi-gram 是相邻两字符组成的片段。对中文短句而言，字符 bi-gram 能在无分词的情况下
     * 捕捉"局部字序相同"，比整串相等宽松、比单字符集合严格。</p>
     *
     * <p>长度不足 2 的文本退化为整串相等判断（相等返回 1，否则 0），避免空 bi-gram 集合。</p>
     *
     * @return Jaccard 系数 0.0~1.0
     */
    double biGramJaccard(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) {
            return a.equals(b) ? 1.0 : 0.0;
        }
        if (a.length() < 2 || b.length() < 2) {
            return a.equals(b) ? 1.0 : 0.0;
        }
        Set<String> gramsA = biGrams(a);
        Set<String> gramsB = biGrams(b);
        Set<String> intersection = new HashSet<>(gramsA);
        intersection.retainAll(gramsB);
        int unionSize = gramsA.size() + gramsB.size() - intersection.size();
        if (unionSize == 0) {
            return 0.0;
        }
        return (double) intersection.size() / unionSize;
    }
    /**
     * 执行内部方法 biGrams。
     *
     * @param text 参数
     * @return 返回值
     */

    private Set<String> biGrams(String text) {
        Set<String> grams = new HashSet<>();
        for (int i = 0; i < text.length() - 1; i++) {
            grams.add(text.substring(i, i + 2));
        }
        return grams;
    }

    /**
     * 余弦相似度。维度不一致或任一向量为零向量时返回 0。结果裁剪到 0.0~1.0。
     */
    double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        if (normA == 0.0 || normB == 0.0) {
            return 0.0;
        }
        double cos = dot / (Math.sqrt(normA) * Math.sqrt(normB));
        return Math.max(0.0, Math.min(1.0, cos));
    }
}
