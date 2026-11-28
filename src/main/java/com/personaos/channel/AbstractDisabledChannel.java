package com.personaos.channel;

/**
 * 未完成或未启用消息通道的公共骨架。
 *
 * <p>当前 Telegram / 飞书先接入统一的 {@link MessageChannel} 路由层，
 * 但暂时还没有真实 HTTP 客户端和鉴权逻辑。这个抽象类负责把“未启用”
 * 和“已启用但尚未完成实现”这两类状态统一成明确异常，避免业务层拿到
 * 平台相关的半成品行为。</p>
 */
public abstract class AbstractDisabledChannel implements MessageChannel {

    /**
     * 当前通道是否已具备最小启用条件。
     *
     * @return 已启用返回 {@code true}
     */
    protected abstract boolean enabled();

    /**
     * 返回当前通道未启用时的说明。
     *
     * @return 禁用原因
     */
    protected abstract String disabledReason();

    /**
     * 统一处理未完成通道的发送请求。
     *
     * @param request 统一外发请求
     * @return 不会真正返回；当前实现恒抛异常
     */
    @Override
    public OutboundMessageResult send(OutboundMessageRequest request) {
        OutboundMessageRequest normalized = request.withDefaults();
        if (!enabled()) {
            throw new MessageChannelException(
                    channel(),
                    normalized.requestId(),
                    0,
                    false,
                    disabledReason()
            );
        }
        throw new MessageChannelException(
                channel(),
                normalized.requestId(),
                0,
                false,
                channel() + " channel is enabled but concrete sender is not implemented yet"
        );
    }
}
