package com.personaos.context;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextOptimizerTest {

    @Test
    void tier0ReturnsOriginalPartsWhenUnderSixtyPercent() {
        ContextOptimizer optimizer = optimizer();
        ContextBudget budget = budget(1_000);

        OptimizedContext context = optimizer.optimize("owner", "session", List.of(
                part("user:1", ContextPartKind.USER_MESSAGE, "keep me", ProtectionLevel.STRICT, Compressibility.NONE),
                part("assistant:1", ContextPartKind.ASSISTANT_MESSAGE, repeated("short ", 20), ProtectionLevel.NORMAL, Compressibility.REPLACE)
        ), budget);

        assertEquals(CompressionTier.TIER_0, context.tier());
        assertTrue(context.prompt().contains("keep me"));
        assertFalse(context.prompt().contains("已裁剪"));
        assertFalse(context.prompt().contains("已省略"));
        assertEquals(0, context.replacementCount());
    }

    @Test
    void tier1SnipsLongCompressibleToolOutput() {
        ContextOptimizer optimizer = optimizer();
        ContextBudget budget = budget(1_000);

        OptimizedContext context = optimizer.optimize("owner", "session", List.of(
                part("tool:1", ContextPartKind.TOOL_OUTPUT, repeated("tool-result ", 260), ProtectionLevel.COMPRESSIBLE, Compressibility.SNIP)
        ), budget);

        assertEquals(CompressionTier.TIER_1, context.tier());
        assertTrue(context.prompt().contains("[已裁剪 TOOL_OUTPUT"));
        assertEquals(1, context.replacementCount());
        assertTrue(context.tokensAfter() < context.tokensBefore());
    }

    @Test
    void tier2ReplacesOldNormalPartsWithPlaceholders() {
        ContextOptimizer optimizer = optimizer();
        ContextBudget budget = budget(1_000);

        OptimizedContext context = optimizer.optimize("owner", "session", List.of(
                part("assistant:old", ContextPartKind.ASSISTANT_MESSAGE, repeated("old reasoning ", 260), ProtectionLevel.NORMAL, Compressibility.REPLACE),
                part("user:now", ContextPartKind.USER_MESSAGE, "current user request", ProtectionLevel.STRICT, Compressibility.NONE)
        ), budget);

        assertEquals(CompressionTier.TIER_2, context.tier());
        assertTrue(context.prompt().contains("[已省略 ASSISTANT_MESSAGE"));
        assertTrue(context.prompt().contains("current user request"));
        assertTrue(context.tokensAfter() < context.tokensBefore());
    }

    @Test
    void tier3CallsSummarizerForEligibleOldParts() {
        AtomicInteger calls = new AtomicInteger();
        ContextOptimizer optimizer = new ContextOptimizer(new InMemoryReplacementCacheStore(), parts -> {
            calls.incrementAndGet();
            return "{\"progress\":[\"summarized\"],\"evidence_refs\":" + parts.stream().map(ContextPart::originalRef).toList() + "}";
        });
        ContextBudget budget = new ContextBudget(1_000, 0.85, 0.60, 0.80, 0.95, 50, 200, 120, 80, "v1");

        OptimizedContext context = optimizer.optimize("owner", "session", List.of(
                part("assistant:1", ContextPartKind.ASSISTANT_MESSAGE, repeated("old assistant ", 220), ProtectionLevel.NORMAL, Compressibility.SUMMARIZE),
                part("assistant:2", ContextPartKind.ASSISTANT_MESSAGE, repeated("more assistant ", 180), ProtectionLevel.NORMAL, Compressibility.SUMMARIZE),
                part("user:now", ContextPartKind.USER_MESSAGE, "current request", ProtectionLevel.STRICT, Compressibility.NONE)
        ), budget);

        assertEquals(CompressionTier.TIER_3, context.tier());
        assertEquals(1, calls.get());
        assertTrue(context.prompt().contains("[context summary]"));
        assertTrue(context.summarizedPartIds().contains("assistant:1"));
    }

    @Test
    void strictUserMessagesAreNeverCompressed() {
        ContextOptimizer optimizer = optimizer();
        ContextBudget budget = budget(400);
        String userText = repeated("must keep user intent ", 40);

        OptimizedContext context = optimizer.optimize("owner", "session", List.of(
                part("assistant:old", ContextPartKind.ASSISTANT_MESSAGE, repeated("old assistant ", 90), ProtectionLevel.NORMAL, Compressibility.REPLACE),
                part("user:strict", ContextPartKind.USER_MESSAGE, userText, ProtectionLevel.STRICT, Compressibility.NONE)
        ), budget);

        assertTrue(context.prompt().contains(userText.trim()));
        assertFalse(context.summarizedPartIds().contains("user:strict"));
        assertTrue(context.protectedPartIds().contains("user:strict"));
    }

    @Test
    void budgetedUserMessagesRemainIntactWhileUnderProtectedUserBudget() {
        ContextOptimizer optimizer = optimizer();
        ContextBudget budget = new ContextBudget(600, 0.85, 0.60, 0.80, 0.95, 50, 1_000, 120, 80, "v1");
        String oldUserText = repeated("older user constraint ", 35);

        OptimizedContext context = optimizer.optimize("owner", "session", List.of(
                part("assistant:old", ContextPartKind.ASSISTANT_MESSAGE, repeated("old assistant ", 80), ProtectionLevel.NORMAL, Compressibility.REPLACE),
                part("user:old", ContextPartKind.USER_MESSAGE, oldUserText, ProtectionLevel.BUDGETED, Compressibility.REPLACE)
        ), budget);

        assertTrue(context.prompt().contains(oldUserText.trim()));
        assertFalse(context.prompt().contains("part=user:old"));
    }

    @Test
    void replacementsAreReusedAcrossTurns() {
        InMemoryReplacementCacheStore cacheStore = new InMemoryReplacementCacheStore();
        ContextOptimizer optimizer = new ContextOptimizer(cacheStore, parts -> "summary");
        ContextBudget budget = budget(1_000);
        List<ContextPart> parts = List.of(
                part("tool:stable", ContextPartKind.TOOL_OUTPUT, repeated("stable output ", 260), ProtectionLevel.COMPRESSIBLE, Compressibility.SNIP)
        );

        OptimizedContext first = optimizer.optimize("owner", "session", parts, budget);
        OptimizedContext second = optimizer.optimize("owner", "session", parts, budget);

        assertEquals(0, first.cacheHitCount());
        assertEquals(1, second.cacheHitCount());
        assertEquals(first.prompt(), second.prompt());
    }

    @Test
    void optimizedContextDoesNotExceedTargetWhenEnoughEligiblePartsExist() {
        ContextOptimizer optimizer = optimizer();
        ContextBudget budget = budget(1_000);

        OptimizedContext context = optimizer.optimize("owner", "session", List.of(
                part("tool:1", ContextPartKind.TOOL_OUTPUT, repeated("tool one ", 400), ProtectionLevel.COMPRESSIBLE, Compressibility.SNIP),
                part("assistant:1", ContextPartKind.ASSISTANT_MESSAGE, repeated("assistant one ", 400), ProtectionLevel.NORMAL, Compressibility.REPLACE),
                part("assistant:2", ContextPartKind.ASSISTANT_MESSAGE, repeated("assistant two ", 400), ProtectionLevel.NORMAL, Compressibility.REPLACE),
                part("user:now", ContextPartKind.USER_MESSAGE, "current request", ProtectionLevel.STRICT, Compressibility.NONE)
        ), budget);

        assertTrue(context.tokensAfter() <= budget.targetTokens(), "tokensAfter=" + context.tokensAfter());
        assertTrue(context.prompt().contains("current request"));
    }

    private ContextOptimizer optimizer() {
        return new ContextOptimizer(new InMemoryReplacementCacheStore(), parts -> "{\"progress\":[\"summary\"],\"evidence_refs\":[]}");
    }

    private ContextBudget budget(int maxTokens) {
        return new ContextBudget(maxTokens, 0.85, 0.60, 0.80, 0.95, 50, 200, 120, 80, "v1");
    }

    private ContextPart part(
            String id,
            ContextPartKind kind,
            String content,
            ProtectionLevel protectionLevel,
            Compressibility compressibility
    ) {
        return ContextPart.of(id, kind, content, protectionLevel, compressibility);
    }

    private String repeated(String text, int count) {
        return text.repeat(count);
    }
}
