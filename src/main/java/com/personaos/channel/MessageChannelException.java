package com.personaos.channel;

/**
 * 消息通道发送异常。
 *
 * <p>异常中保留 channel、requestId、状态码和是否可重试，方便 Worker 后续
 * 区分“平台拒绝请求”“临时网络抖动”“未支持的通道”等不同失败模式。</p>
 *
 * @since 0.0.1
 */
public class MessageChannelException extends RuntimeException {

    private final String channel;
    private final String requestId;
    private final int statusCode;
    private final boolean retryable;

    /**
     * 创建不带 cause 的通道异常。
     *
     * @param channel 失败通道
     * @param requestId 请求 ID
     * @param statusCode 状态码，网络或本地错误时为 {@code 0}
     * @param retryable 是否可由调用方重试
     * @param message 错误说明
     */
    public MessageChannelException(String channel, String requestId, int statusCode,
                                   boolean retryable, String message) {
        super(message);
        this.channel = channel;
        this.requestId = requestId;
        this.statusCode = statusCode;
        this.retryable = retryable;
    }

    /**
     * 创建带 cause 的通道异常。
     *
     * @param channel 失败通道
     * @param requestId 请求 ID
     * @param statusCode 状态码，网络或本地错误时为 {@code 0}
     * @param retryable 是否可由调用方重试
     * @param message 错误说明
     * @param cause 原始异常
     */
    public MessageChannelException(String channel, String requestId, int statusCode,
                                   boolean retryable, String message, Throwable cause) {
        super(message, cause);
        this.channel = channel;
        this.requestId = requestId;
        this.statusCode = statusCode;
        this.retryable = retryable;
    }

    /**
     * 返回失败通道。
     *
     * @return 通道名
     */
    public String channel() {
        return channel;
    }

    /**
     * 返回请求 ID。
     *
     * @return 请求 ID
     */
    public String requestId() {
        return requestId;
    }

    /**
     * 返回平台或网关状态码。
     *
     * @return 状态码，网络异常时为 {@code 0}
     */
    public int statusCode() {
        return statusCode;
    }

    /**
     * 返回该失败是否适合重试。
     *
     * @return 可重试返回 {@code true}
     */
    public boolean retryable() {
        return retryable;
    }
}
