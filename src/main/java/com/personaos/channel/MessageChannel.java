package com.personaos.channel;

/**
 * 消息发送通道的统一接口。
 *
 * <p>PersonaOS 不应该把微信、Telegram、飞书等平台细节写进运行时内核、
 * Agent 或审批流程里。每一种外部平台都应该实现一个 {@code MessageChannel}
 * 适配器，由 {@link MessageDeliveryService} 在发送时按 channel 名称选择。</p>
 *
 * <p>当前第一个实现是 {@code WECHAT}，后续新增 {@code TELEGRAM}、{@code FEISHU}
 * 时，只需要新增适配器并注册为 Spring Bean。</p>
 *
 * @since 0.0.1
 */
public interface MessageChannel {

    /**
     * 返回当前适配器支持的通道名称。
     *
     * @return 大写通道名，例如 {@code WECHAT}
     */
    String channel();

    /**
     * 判断当前适配器是否支持请求里的通道名。
     *
     * @param requestedChannel 调用方请求的通道名
     * @return 支持返回 {@code true}，否则返回 {@code false}
     */
    default boolean supports(String requestedChannel) {
        return requestedChannel != null && channel().equalsIgnoreCase(requestedChannel);
    }

    /**
     * 发送一条外发消息。
     *
     * @param request 统一外发消息请求
     * @return 统一外发消息结果
     * @throws MessageChannelException 当通道不可用、请求被拒绝或发送失败时抛出
     */
    OutboundMessageResult send(OutboundMessageRequest request);
}
