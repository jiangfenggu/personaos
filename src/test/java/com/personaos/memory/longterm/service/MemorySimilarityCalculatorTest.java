package com.personaos.memory.longterm.service;

import com.personaos.config.MemoryProperties;
import com.personaos.rag.EmbeddingProvider;
import com.personaos.rag.EmbeddingService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link MemorySimilarityCalculator} 单元测试。
 *
 * <p>重点验证两级策略：文本降级默认可用；配了向量但 embedding 是 placeholder 时自动回落。</p>
 */
class MemorySimilarityCalculatorTest {

    private final EmbeddingService embeddingService = mock(EmbeddingService.class);
    private final MemoryProperties properties = new MemoryProperties();
    private final MemorySimilarityCalculator calculator =
            new MemorySimilarityCalculator(embeddingService, properties);

    @Test
    void identicalNormalizedTextIsFullySimilar() {
        // 仅标点/空格差异，规范化后相同 → 1.0
        assertThat(calculator.similarity("喜欢简短回复。", "喜欢简短回复"))
                .isEqualTo(1.0);
    }

    @Test
    void similarChineseShortSentencesScoreHigh() {
        double sim = calculator.similarity("以后回复我都简短一点", "以后回复我尽量简短一点");
        // bi-gram Jaccard 对"相似但不相同"的中文短句给出中等偏高分（约 0.58）。
        // 这也印证默认阈值 0.90 是保守的：只有几乎重复才会被相似合并。
        assertThat(sim).isGreaterThan(0.5);
        assertThat(sim).isLessThan(0.9);
    }

    @Test
    void unrelatedTextScoresLow() {
        double sim = calculator.similarity("喜欢喝咖啡", "明天要开会");
        assertThat(sim).isLessThan(0.2);
    }

    @Test
    void blankInputReturnsZero() {
        assertThat(calculator.similarity("", "任意")).isEqualTo(0.0);
        assertThat(calculator.similarity("任意", null)).isEqualTo(0.0);
    }

    @Test
    void doesNotUseVectorWhenDisabled() {
        properties.getEvolution().getMergeSimilar().setUseVector(false);
        assertThat(calculator.shouldUseVector()).isFalse();
    }

    @Test
    void fallsBackToTextWhenEmbeddingIsPlaceholder() {
        properties.getEvolution().getMergeSimilar().setUseVector(true);
        EmbeddingProvider placeholder = mock(EmbeddingProvider.class);
        when(placeholder.name()).thenReturn("placeholder");
        when(embeddingService.active()).thenReturn(placeholder);

        assertThat(calculator.shouldUseVector()).isFalse();
    }

    @Test
    void usesVectorWhenEnabledAndRealProvider() {
        properties.getEvolution().getMergeSimilar().setUseVector(true);
        EmbeddingProvider real = mock(EmbeddingProvider.class);
        when(real.name()).thenReturn("ollama");
        when(embeddingService.active()).thenReturn(real);

        assertThat(calculator.shouldUseVector()).isTrue();
    }
}
