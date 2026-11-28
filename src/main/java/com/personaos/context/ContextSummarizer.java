package com.personaos.context;

import java.util.List;

/**
 * 上下文摘要接口。
 *
 * <p>新增这个接口是为了让 Tier 3 增量摘要的编排和具体 LLM 调用解耦。
 * 第一轮实现中，{@link ContextOptimizer} 使用确定性的默认摘要，测试中也可以注入 fake
 * summarizer；后续可以实现一个调用 Claude/DeepSeek/OpenAI 的版本。</p>
 */
public interface ContextSummarizer {

    /**
     * 把一批旧上下文片段摘要成结构化文本。
     *
     * <p>调用方应只传入保护窗口之外、且不属于 {@link ProtectionLevel#STRICT} 的片段。
     * 返回值会作为 {@link ContextPartKind#SUMMARY_BLOCK} 注入后续 prompt。</p>
     *
     * @param parts 需要被折叠的旧上下文片段
     * @return 摘要文本；返回空文本时优化器会放弃本次摘要
     */
    String summarize(List<ContextPart> parts);
}
