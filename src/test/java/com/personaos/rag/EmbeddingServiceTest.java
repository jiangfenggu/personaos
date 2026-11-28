package com.personaos.rag;

import com.personaos.config.RagProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EmbeddingServiceTest {

    private final RagProperties properties = new RagProperties();
    private final EmbeddingService service = new EmbeddingService(
            List.of(fixed("placeholder"), fixed("ollama")), properties);

    @Test
    void defaultsToPlaceholder() {
        assertEquals("placeholder", service.active().name());
    }

    @Test
    void selectsConfiguredProvider() {
        properties.getEmbedding().setProvider("ollama");
        assertEquals("ollama", service.active().name());
    }

    @Test
    void fallsBackToPlaceholderForUnknownProvider() {
        properties.getEmbedding().setProvider("does-not-exist");
        assertEquals("placeholder", service.active().name());
    }

    private static EmbeddingProvider fixed(String name) {
        return new EmbeddingProvider() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public int dimension() {
                return 2;
            }

            @Override
            public float[] embed(String text) {
                return new float[]{1f, 0f};
            }
        };
    }
}
