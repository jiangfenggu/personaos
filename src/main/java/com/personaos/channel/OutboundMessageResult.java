package com.personaos.channel;

/**
 * 统一外发消息结果。
 *
 * <p>所有平台适配器都返回这个结构，调用方可以统一记录状态码、请求 ID、
 * 尝试次数和平台响应摘要，不需要解析不同平台的原始响应格式。</p>
 *
 * @param channel 实际发送通道
 * @param success 是否发送成功
 * @param statusCode 平台或网关返回的状态码，网络异常时通常为 {@code 0}
 * @param requestId 本次发送请求 ID
 * @param message 平台响应摘要或错误说明
 * @param attempts 实际尝试次数
 * @since 0.0.1
 */
public record OutboundMessageResult(
        String channel,
        boolean success,
        int statusCode,
        String requestId,
        String message,
        int attempts
) {
}
