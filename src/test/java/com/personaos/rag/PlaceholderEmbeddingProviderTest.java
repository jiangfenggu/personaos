package com.personaos.rag;

import com.personaos.config.RagProperties;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaceholderEmbeddingProviderTest {

    private final RagProperties properties = new RagProperties();
    private final PlaceholderEmbeddingProvider provider = new PlaceholderEmbeddingProvider(properties);

    @Test
    void dimensionMatchesConfig() {
        properties.getEmbedding().setDimension(768);
        assertEquals(768, provider.dimension());
        assertEquals(768, provider.embed("hello world").length);
    }

    @Test
    void deterministicForSameText() {
        assertArrayEquals(provider.embed("PersonaOS 是一个 agent 操作系统"),
                provider.embed("PersonaOS 是一个 agent 操作系统"));
    }

    @Test
    void producesNormalizedUnitVector() {
        float[] vector = provider.embed("some content here");
        double norm = 0.0;
        for (float component : vector) {
            norm += (double) component * component;
        }
        assertEquals(1.0, Math.sqrt(norm), 1e-3);
    }

    @Test
    void emptyTextProducesNonZeroVector() {
        float[] vector = provider.embed("");
        double norm = 0.0;
        for (float component : vector) {
            norm += (double) component * component;
        }
        assertTrue(norm > 0.0);
    }

    @Test
    void differentTextProducesDifferentVector() {
        assertFalse(Arrays.equals(provider.embed("apple"), provider.embed("zebra")));
    }
}
