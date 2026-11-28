package com.personaos.channel;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * 统一消息投递服务。
 *
 * <p>业务代码只依赖这个服务，不直接依赖具体平台客户端。这样审批流程、
 * Worker 和 Agent 不需要知道消息最终是通过微信、Telegram 还是飞书发出。</p>
 *
 * <p>Spring 会把所有 {@link MessageChannel} Bean 注入到 {@code channels} 中。
 * 发送时本服务按 {@link OutboundMessageRequest#channel()} 找到匹配适配器。</p>
 *
 * @since 0.0.1
 */
@Service
@RequiredArgsConstructor
public class MessageDeliveryService {

    /**
     * 历史兼容默认通道。
     *
     * <p>当前项目已有微信入口和草稿审批链路，所以未显式传 channel 时继续按
     * {@code WECHAT} 处理，避免破坏既有行为。</p>
     */
    public static final String DEFAULT_CHANNEL = "WECHAT";

    private final List<MessageChannel> channels;

    /**
     * 按 channel 路由并发送消息。
     *
     * @param request 外发消息请求，可省略 channel 或 requestId
     * @return 具体通道返回的发送结果
     * @throws MessageChannelException 当没有匹配通道或发送失败时抛出
     */
    public OutboundMessageResult send(OutboundMessageRequest request) {
        OutboundMessageRequest normalized = request.withDefaults();
        return channels.stream()
                .filter(channel -> channel.supports(normalized.channel()))
                .findFirst()
                .orElseThrow(() -> new MessageChannelException(
                        normalized.channel(),
                        normalized.requestId(),
                        0,
                        false,
                        "unsupported message channel: " + normalized.channel()))
                .send(normalized);
    }

    /**
     * 便捷发送方法。
     *
     * @param channel 目标通道，例如 {@code WECHAT}
     * @param toId 外部平台收件人 ID
     * @param content 消息内容
     * @param requestId 幂等请求 ID
     * @return 发送结果
     */
    public OutboundMessageResult send(String channel, String toId, String content, String requestId) {
        return send(new OutboundMessageRequest(channel, toId, content, requestId));
    }

    /**
     * 生成带业务前缀的请求 ID。
     *
     * <p>requestId 会被传给具体通道适配器，用来做日志串联和未来幂等控制。
     * 微信网关目前会把它放进 HTTP 请求体。</p>
     *
     * @param prefix 请求 ID 前缀
     * @return 形如 {@code prefix-uuid} 的请求 ID
     */
    public static String newRequestId(String prefix) {
        String safePrefix = prefix == null || prefix.isBlank() ? "msg" : prefix;
        return safePrefix + "-" + UUID.randomUUID();
    }
}
