package com.personaos.ai.gateway;

/**
 * 一次 AI 请求可使用的中转 endpoint 凭据。
 *
 * <p>该对象是运行时临时容器，包含调用所需的 URL、明文 API Key、模型和超时配置。
 * 它不落库、不返回给 HTTP 接口，只在单次调用链内使用。</p>
 *
 * @param endpoint 生产 endpoint
 * @param apiKey 明文 API Key
 */
public record GatewayEndpointLease(AiGatewayEndpoint endpoint, String apiKey) {
}
