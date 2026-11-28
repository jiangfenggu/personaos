package com.personaos.context;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextAssemblerTest {

    private final ContextAssembler assembler = new ContextAssembler();

    @Test
    void assembleSortsByPriorityAndRendersSections() {
        String context = assembler.assemble(List.of(
                ContextBlock.of("memory", "长期记忆", "memory", 30, 1000),
                ContextBlock.of("environment", "当前环境感知", "env", 10, 1000)
        ));

        assertTrue(context.indexOf("当前环境感知") < context.indexOf("长期记忆"));
        assertTrue(context.contains("### 当前环境感知 ###\nenv"));
        assertTrue(context.contains("### 长期记忆 ###\nmemory"));
    }

    @Test
    void assembleRespectsTotalBudget() {
        String context = assembler.assemble(List.of(
                ContextBlock.of("a", "A", "1234567890", 10, 1000),
                ContextBlock.of("b", "B", "abcdefghijklmnopqrstuvwxyz", 20, 1000)
        ), 32);

        assertTrue(context.length() <= 32);
        assertTrue(context.contains("### A ###"));
    }

    @Test
    void socialBlocksAddsMemoryFallbackWhenNoMemoryBlocksExist() {
        List<ContextBlock> blocks = assembler.socialBlocks(
                Map.of("date", "2026-05-19", "time", "10:00:00"),
                "history",
                List.of()
        );

        String context = assembler.assemble(blocks);

        assertTrue(context.contains("### 当前环境感知 ###"));
        assertTrue(context.contains("### 最近对话记忆 ###"));
        assertTrue(context.contains("### 长期记忆 ###"));
        assertTrue(context.contains("暂无可用长期记忆"));
        assertFalse(context.contains("null"));
    }
    @Test
    void assemblePartsSortsAndMapsBlockTypes() {
        List<ContextPart> parts = assembler.assembleParts(List.of(
                ContextBlock.of("memory", "Memory", "memory", 30, 1000),
                ContextBlock.of("conversation_history", "History", "history", 20, 1000),
                ContextBlock.of("environment", "Environment", "env", 10, 1000)
        ));

        assertEquals(3, parts.size());
        assertEquals(ContextPartKind.ENVIRONMENT, parts.get(0).kind());
        assertEquals(ContextPartKind.USER_MESSAGE, parts.get(1).kind());
        assertEquals(ProtectionLevel.BUDGETED, parts.get(1).protectionLevel());
        assertEquals(ContextPartKind.MEMORY_BLOCK, parts.get(2).kind());
        assertTrue(parts.get(0).content().contains("### Environment ###"));
    }

    @Test
    void renderPartsUsesStablePartHeaders() {
        String rendered = assembler.renderParts(List.of(
                ContextPart.of("part:1", ContextPartKind.MEMORY_BLOCK, "memory", ProtectionLevel.NORMAL, Compressibility.REPLACE)
        ));

        assertTrue(rendered.contains("### MEMORY_BLOCK part:1 ###"));
        assertTrue(rendered.contains("memory"));
    }
}
