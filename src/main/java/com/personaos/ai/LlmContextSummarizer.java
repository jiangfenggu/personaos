package com.personaos.ai;

import com.personaos.config.ContextSummarizerProperties;
import com.personaos.context.ContextPart;
import com.personaos.context.ContextSummarizer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 调用真实 LLM 的上下文摘要器（补齐 {@link ContextSummarizer} 的"假实现"缺口）。
 *
 * <p>在此之前，{@link com.personaos.context.ContextOptimizer} 只有一个返回<b>写死空 JSON</b> 的默认摘要器，
 * Tier 3 压缩链路能跑但摘要内容永远为空——这是典型的"能跑但不产生真实效果"。本类通过
 * {@link AiRouterService} 调真实模型，把一批旧上下文片段压成一段结构化摘要。</p>
 *
 * <p><b>为什么放在 {@code ai} 包而不是 {@code context} 包</b>：{@link ContextOptimizer} 所在的 {@code context}
 * 包是底层压缩库，刻意不依赖任何 AI provider。本类依赖 {@code ai}（模型路由）和 {@code context}（摘要接口），
 * 因此放在 {@code ai} 包，保持 {@code ai → context} 的单向依赖，不污染压缩库。</p>
 *
 * <p><b>安全与降级边界</b>：摘要是压缩优化而非主回复，任何异常/超时/模型不可用都<b>回落到空摘要</b>
 * （返回空串，优化器会放弃本次摘要并保留原片段），绝不把 "AI 暂时不可用" 这类兜底文本当摘要注入 prompt。
 * 调用带超时，超时后不阻塞回复主链路。默认关闭（见 {@link ContextSummarizerProperties}），
 * 关闭时该 bean 直接返回空摘要，等价于原确定性行为。</p>
 */
@Slf4j
@Component
public class LlmContextSummarizer implements ContextSummarizer {

    /**
     * 摘要系统提示词。要求模型只输出结构化要点，不寒暄、不发挥，保证摘要可作为后续 prompt 的可信压缩层。
     */
    private static final String SUMMARY_SYSTEM_PROMPT = """
            你是上下文压缩助手。请把下面的多段历史上下文压缩成一段简短的中文结构化摘要，只保留对后续对话有用的信息：
            进展、已达成的决定、用户明确约束、未完成事项、风险点。要求：
            1. 只输出摘要正文，不要寒暄、不要解释、不要复述原文；
            2. 用分号或短句分点，控制在 200 字以内；
            3. 不要编造原文没有的信息。
            """;

    private final AiRouterService aiRouterService;
    private final ContextSummarizerProperties properties;
    private final ExecutorService executor;
    /**
     * 构造基于 LLM 的上下文摘要器。
     *
     * @param aiRouterService AI 路由
     * @param properties 摘要配置
     */

    public LlmContextSummarizer(AiRouterService aiRouterService, ContextSummarizerProperties properties) {
        this.aiRouterService = aiRouterService;
        this.properties = properties;
        this.executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable);
            thread.setName("context-summarizer");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * 把一批旧上下文片段摘要成结构化文本。
     *
     * <p>未启用、片段为空、调用失败/超时、或模型返回兜底文本时，一律返回空串，由优化器放弃本次摘要。</p>
     *
     * @param parts 需要被折叠的旧上下文片段
     * @return 摘要文本；任何异常路径都返回空串（安全降级）
     */
    @Override
    public String summarize(List<ContextPart> parts) {
        if (!properties.isEnabled()) {
            return "";
        }
        if (parts == null || parts.isEmpty()) {
            return "";
        }
        String userMessage = buildSummaryInput(parts);
        if (!StringUtils.hasText(userMessage)) {
            return "";
        }

        Future<String> future = executor.submit(() -> {
            String route = StringUtils.hasText(properties.getRoute()) ? properties.getRoute() : null;
            AiChatResult result = aiRouterService.chat(route, SUMMARY_SYSTEM_PROMPT, userMessage);
            // 路由层的失败兜底直接判 success 标记，不再匹配兜底文案字符串。
            if (result == null || !result.success()) {
                return null;
            }
            return result.reply();
        });

        try {
            String reply = future.get(Math.max(1000, properties.getTimeoutMs()), TimeUnit.MILLISECONDS);
            if (!StringUtils.hasText(reply)) {
                // 模型不可用：回落空摘要，绝不把兜底文本注入 prompt。
                log.warn("[context-summarizer] 摘要不可用，回落空摘要");
                return "";
            }
            return reply.trim();
        } catch (Exception e) {
            // 超时/中断/调用异常都不能拖垮回复主链路：取消任务并回落空摘要。
            future.cancel(true);
            log.warn("[context-summarizer] 摘要失败，回落空摘要：{}", e.getMessage());
            return "";
        }
    }

    /**
     * 把待摘要片段拼成模型输入。按类型标注每段来源，单段正文超长时截断，避免摘要 prompt 本身超预算。
     */
    private String buildSummaryInput(List<ContextPart> parts) {
        return parts.stream()
                .map(part -> {
                    String content = part.content() == null ? "" : part.content().trim();
                    if (content.length() > properties.getMaxPartChars()) {
                        content = content.substring(0, properties.getMaxPartChars());
                    }
                    return "【" + part.kind() + "】" + content;
                })
                .filter(StringUtils::hasText)
                .collect(Collectors.joining("\n"));
    }
}
