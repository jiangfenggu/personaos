package com.personaos.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 上下文摘要器配置。
 *
 * <p>控制 Tier 3 增量摘要是否调用真实 LLM。默认<b>关闭</b>：关闭时 {@link com.personaos.context.ContextOptimizer}
 * 使用确定性的空摘要（不烧 token、行为可复现），开启后才走 {@link com.personaos.ai.AiRouterService} 调真实模型。</p>
 *
 * <p>之所以默认关闭：摘要发生在高压缩水位（Tier 3），会额外发起一次模型调用。本机自用、上下文通常不超预算时
 * 没必要付这个成本；只有在长会话频繁触顶预算时，真实摘要才有价值。启用与否由使用者按实际负载决定。</p>
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "personaos.context.summarizer")
public class ContextSummarizerProperties {

    /** 是否启用真实 LLM 摘要。默认关闭，关闭时回落到确定性空摘要。 */
    private boolean enabled = false;

    /**
     * 摘要使用的模型路由。为空时走 {@link com.personaos.ai.AiRouterService} 的默认路由 + fallback 链，
     * 不硬绑某家模型。
     */
    private String route = "";

    /**
     * 单次摘要调用的超时毫秒数。摘要是压缩优化而非主回复，超时后回落空摘要，不拖垮回复主链路。
     */
    private long timeoutMs = 8000;

    /** 参与摘要的片段正文单条最大截断长度，避免把超长片段整体塞进摘要 prompt 浪费 token。 */
    private int maxPartChars = 1200;

    /** 摘要 system prompt，约束模型只做结构化摘要、不发挥。 */
    private String systemPrompt =
            "你是上下文压缩助手。请把给定的多段历史上下文压缩成简洁的结构化摘要，"
            + "只保留进展、决定、用户约束、待办、风险和证据引用，不要新增信息、不要发挥、不要寒暄。";

    /** 摘要 user prompt 前缀，拼在待摘要正文之前。 */
    private String promptPrefix = "请摘要以下上下文片段：";
}
