package com.personaos.channel;

/**
 * 统一外发消息请求。
 *
 * <p>这个对象是运行时和具体平台适配器之间的最小接口。它只表达“发给谁、
 * 发什么、走哪个通道、这次请求的幂等 ID 是什么”，不包含微信、Telegram、
 * 飞书各自的 HTTP 协议细节。</p>
 *
 * @param channel 目标通道，例如 {@code WECHAT}、{@code TELEGRAM}、{@code FEISHU}
 * @param toId 外部平台收件人 ID
 * @param content 消息正文
 * @param requestId 幂等请求 ID，用于日志追踪和未来去重
 * @since 0.0.1
 */
public record OutboundMessageRequest(String channel, String toId, String content, String requestId) {

    /**
     * 补齐默认 channel 和 requestId。
     *
     * @return 带默认值的新请求对象
     */
    public OutboundMessageRequest withDefaults() {
        String normalizedChannel = channel == null || channel.isBlank()
                ? MessageDeliveryService.DEFAULT_CHANNEL
                : channel.trim().toUpperCase();
        String normalizedRequestId = requestId == null || requestId.isBlank()
                ? MessageDeliveryService.newRequestId(normalizedChannel.toLowerCase())
                : requestId;
        return new OutboundMessageRequest(normalizedChannel, toId, content, normalizedRequestId);
    }
}
