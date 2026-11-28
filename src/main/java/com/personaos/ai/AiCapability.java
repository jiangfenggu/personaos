package com.personaos.ai;

/**
 * AI 提供方能力枚举。
 *
 * <p>用于描述某个 {@link AiProvider} 支持的能力集合，供路由与健康探测判断
 * 是否可以承接特定请求。</p>
 */
public enum AiCapability {
    /** 文本对话 / 补全。 */
    CHAT,
    /** 向量嵌入。 */
    EMBEDDING,
    /** 工具调用（function calling）。 */
    TOOL_CALL,
    /** 多模态视觉理解。 */
    VISION
}
