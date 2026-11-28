package com.personaos.wechat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.channel.MessageChannel;
import com.personaos.channel.MessageChannelException;
import com.personaos.channel.MessageDeliveryService;
import com.personaos.channel.OutboundMessageRequest;
import com.personaos.channel.OutboundMessageResult;
import com.personaos.config.PersonaProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * 微信消息通道适配器。
 *
 * <p>这个类是通用 {@link MessageChannel} 的微信实现，负责把 PersonaOS 内部的
 * {@link OutboundMessageRequest} 转换成外部 Python 微信网关的 {@code /send}
 * HTTP 请求。</p>
 *
 * <p>可靠性策略：</p>
 * <ul>
 *     <li>请求体携带 {@code requestId}，为未来幂等发送和日志追踪做准备。</li>
 *     <li>4xx 视为调用方请求错误，不自动重试。</li>
 *     <li>5xx 和网络异常视为临时失败，按配置最多重试 {@code maxRetries} 次。</li>
 *     <li>超时时间读取 {@code personaos.wechat.send-timeout-ms}。</li>
 * </ul>
 *
 * @since 0.0.1
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WechatGatewayClient implements MessageChannel {

    /**
     * 微信通道名称。
     */
    public static final String CHANNEL = "WECHAT";

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final PersonaProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * {@inheritDoc}
     */
    @Override
    public String channel() {
        return CHANNEL;
    }

    /**
     * 兼容旧调用点的微信发送方法。
     *
     * <p>新增代码应该优先调用 {@link MessageDeliveryService}，而不是直接调用本方法。
     * 保留该方法是为了降低本次抽象通道时的改动面。</p>
     *
     * @param toId 微信收件人 ID
     * @param content 消息内容
     * @throws MessageChannelException 发送失败时抛出
     */
    public void sendMessage(String toId, String content) {
        send(new OutboundMessageRequest(
                CHANNEL,
                toId,
                content,
                MessageDeliveryService.newRequestId("wechat")
        ));
    }

    /**
     * 通过微信网关发送消息。
     *
     * @param request 统一外发消息请求
     * @return 微信网关发送结果
     * @throws MessageChannelException 网关未配置、4xx、重试耗尽或网络异常时抛出
     */
    @Override
    public OutboundMessageResult send(OutboundMessageRequest request) {
        OutboundMessageRequest normalized = request.withDefaults();
        String baseUrl = properties.getWechat().getGatewayUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new MessageChannelException(CHANNEL, normalized.requestId(), 0, false,
                    "wechat gateway-url is not configured");
        }

        String url = baseUrl.endsWith("/") ? baseUrl + "send" : baseUrl + "/send";
        // 请求超时不等于发送失败；只有网关承诺 requestId 去重时才能重试。
        int maxAttempts = properties.getWechat().isGatewayIdempotent()
                ? Math.max(1, properties.getWechat().getMaxRetries()) : 1;
        MessageChannelException lastFailure = null;
        long startedAt = System.nanoTime();

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                OutboundMessageResult result = sendOnce(url, normalized, attempt);
                long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
                log.info("[wechat-gateway] send ok requestId={} target={} attempts={} elapsedMs={}",
                        normalized.requestId(), normalized.toId(), attempt, elapsedMs);
                return result;
            } catch (MessageChannelException e) {
                lastFailure = e;
                if (!e.retryable() || attempt >= maxAttempts) {
                    log.warn("[wechat-gateway] send failed requestId={} status={} retryable={} attempts={} reason={}",
                            normalized.requestId(), e.statusCode(), e.retryable(), attempt, e.getMessage());
                    throw e;
                }
                sleepBeforeRetry(attempt, normalized.requestId());
            }
        }

        throw lastFailure == null
                ? new MessageChannelException(CHANNEL, normalized.requestId(), 0, true,
                "wechat gateway send failed")
                : lastFailure;
    }

    /**
     * 执行单次 HTTP 调用。
     *
     * @param url 网关发送地址
     * @param outbound 已补齐默认值的发送请求
     * @param attempt 当前尝试次数
     * @return 单次调用成功结果
     */
    private OutboundMessageResult sendOnce(String url, OutboundMessageRequest outbound, int attempt) {
        try {
            ObjectNode rootNode = objectMapper.createObjectNode();
            rootNode.put("to", outbound.toId());
            rootNode.put("content", outbound.content());
            rootNode.put("requestId", outbound.requestId());

            Request.Builder builder = new Request.Builder()
                    .url(url)
                    .post(RequestBody.create(objectMapper.writeValueAsString(rootNode), JSON));
            String token = properties.getWechat().getGatewayToken();
            if (token != null && !token.isBlank()) {
                builder.header("X-PersonaOS-Gateway-Token", token);
            }
            Request request = builder.build();

            try (Response response = httpClient().newCall(request).execute()) {
                String body = response.body() != null ? response.body().string() : "";
                if (properties.getWechat().isGatewayStrictResponse()) {
                    // A local HTTP success, simulated send, or malformed receipt is not a real send.
                    com.fasterxml.jackson.databind.JsonNode receipt;
                    try {
                        receipt = objectMapper.readTree(body);
                    } catch (IOException invalid) {
                        receipt = null;
                    }
                    String status = receipt == null ? "" : receipt.path("status").asText();
                    if ("UNKNOWN".equals(status) || "SENDING".equals(status)
                            || (response.isSuccessful() && (response.code() != 200
                            || !"SENT".equals(status)
                            || !outbound.requestId().equals(receipt.path("requestId").asText())))) {
                        throw new MessageChannelException(CHANNEL, outbound.requestId(), 0, false,
                                "wechat gateway did not confirm this send; reconcile before retrying");
                    }
                }
                if (response.isSuccessful()) {
                    return new OutboundMessageResult(CHANNEL, true, response.code(),
                            outbound.requestId(), properties.getWechat().isGatewayStrictResponse()
                                    ? "gateway confirmed local client submission" : body, attempt);
                }

                boolean retryable = response.code() >= 500;
                throw new MessageChannelException(CHANNEL, outbound.requestId(), response.code(), retryable,
                        "wechat gateway returned status " + response.code());
            }
        } catch (MessageChannelException e) {
            throw e;
        } catch (IOException e) {
            throw new MessageChannelException(CHANNEL, outbound.requestId(), 0, true,
                    "wechat gateway network error: " + e.getMessage(), e);
        } catch (Exception e) {
            throw new MessageChannelException(CHANNEL, outbound.requestId(), 0, false,
                    "wechat gateway send failed: " + e.getMessage(), e);
        }
    }

    /**
     * 构建带配置化超时的 HTTP 客户端。
     *
     * @return OkHttp 客户端
     */
    private OkHttpClient httpClient() {
        int timeoutMs = Math.max(1000, properties.getWechat().getSendTimeoutMs());
        return new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(properties.getWechat().isGatewayIdempotent())
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build();
    }

    /**
     * 在下一次重试前等待一小段时间。
     *
     * <p>当前使用轻量指数退避，最长 1 秒，避免微信网关短暂抖动时立刻打满请求。</p>
     *
     * @param attempt 当前失败的尝试次数
     * @param requestId 请求 ID
     */
    private void sleepBeforeRetry(int attempt, String requestId) {
        long delayMs = Math.min(1000L, 100L * (1L << Math.max(0, attempt - 1)));
        log.info("[wechat-gateway] retry scheduled requestId={} delayMs={}", requestId, delayMs);
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MessageChannelException(CHANNEL, requestId, 0, true,
                    "interrupted before wechat gateway retry", e);
        }
    }
}
