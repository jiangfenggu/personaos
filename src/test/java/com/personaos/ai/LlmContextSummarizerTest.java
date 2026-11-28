package com.personaos.ai;

import com.personaos.config.ContextSummarizerProperties;
import com.personaos.context.ContextPart;
import com.personaos.context.ContextPartKind;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link LlmContextSummarizer} 单元测试。
 *
 * <p>重点验证安全降级边界：未启用不调模型；模型不可用/兜底文本/异常一律回落空摘要，
 * 绝不把兜底话术当摘要注入。</p>
 */
class LlmContextSummarizerTest {

    private final AiRouterService router = mock(AiRouterService.class);

    private LlmContextSummarizer summarizer(boolean enabled) {
        ContextSummarizerProperties props = new ContextSummarizerProperties();
        props.setEnabled(enabled);
        props.setTimeoutMs(5000);
        return new LlmContextSummarizer(router, props);
    }

    private List<ContextPart> parts() {
        return List.of(
                ContextPart.of("p1", ContextPartKind.GENERAL, "用户上周说要联系张三", null, null),
                ContextPart.of("p2", ContextPartKind.GENERAL, "任务已完成脚本生成", null, null)
        );
    }

    @Test
    void disabledReturnsEmptyWithoutCallingModel() {
        String result = summarizer(false).summarize(parts());

        assertEquals("", result);
        verify(router, never()).chat(any(), any(), any());
    }

    @Test
    void enabledReturnsTrimmedModelSummary() {
        when(router.chat(any(), any(), any()))
                .thenReturn(AiChatResult.ok("  进展：脚本已生成；待办：联系张三  ", "DEEPSEEK_DEFAULT"));

        String result = summarizer(true).summarize(parts());

        assertEquals("进展：脚本已生成；待办：联系张三", result);
    }

    @Test
    void fallbackReplyFallsBackToEmpty() {
        when(router.chat(any(), any(), any()))
                .thenReturn(AiChatResult.failure("AI 暂时不可用，请稍后再试", "unknown"));

        String result = summarizer(true).summarize(parts());

        // 兜底话术绝不能当摘要注入 prompt。
        assertEquals("", result);
    }

    @Test
    void modelExceptionFallsBackToEmpty() {
        when(router.chat(any(), any(), any())).thenThrow(new RuntimeException("boom"));

        String result = summarizer(true).summarize(parts());

        assertEquals("", result);
    }

    @Test
    void emptyPartsReturnsEmpty() {
        assertEquals("", summarizer(true).summarize(List.of()));
        assertTrue(summarizer(true).summarize(null).isEmpty());
    }
}
