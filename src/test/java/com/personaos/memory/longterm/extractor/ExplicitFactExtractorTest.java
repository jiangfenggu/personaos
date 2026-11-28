package com.personaos.memory.longterm.extractor;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExplicitFactExtractorTest {

    private final ExplicitFactExtractor extractor = new ExplicitFactExtractor();

    @Test
    void extractsExplicitPreferenceIdentityAndConstraintFactsInOrder() {
        List<String> facts = extractor.extractFacts("以后回复我简短一点。我喜欢直接说结论，记住涉及付款必须先问我。");

        assertEquals(List.of(
                "以后回复我简短一点",
                "记住涉及付款必须先问我",
                "我喜欢直接说结论"
        ), facts);
    }

    @Test
    void normalizesWhitespaceAndDeduplicatesFacts() {
        List<String> facts = extractor.extractFacts("以后回复我简短一点。以后回复我简短一点，  请直接给结论。");

        assertEquals(List.of("以后回复我简短一点", "请直接给结论"), facts);
    }

    @Test
    void ignoresEmptyOrImplicitConversation() {
        assertTrue(extractor.extractFacts(null).isEmpty());
        assertTrue(extractor.extractFacts("今天还不错，哈哈").isEmpty());
    }

    @Test
    void normalizeTextReplacesLineBreaksAndTrims() {
        assertEquals("请用 中文 回复", extractor.normalizeText("  请用\n中文\r回复  "));
    }
}
