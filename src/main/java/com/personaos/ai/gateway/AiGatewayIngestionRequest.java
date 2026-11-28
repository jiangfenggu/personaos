package com.personaos.ai.gateway;

/**
 * AI 中转候选导入请求。
 *
 * @param sourceType 来源类型，例如 MANUAL 或 CRAWLER
 * @param sourceId 来源内部 ID
 * @param sourceUrl 发现来源地址
 * @param name 展示名称
 * @param baseUrl 中转基础地址
 * @param apiKey 明文 API Key，仅用于入库前加密，不会返回给调用方
 * @param providerType 协议类型
 * @param model 模型名称
 */
public record AiGatewayIngestionRequest(
        String sourceType,
        String sourceId,
        String sourceUrl,
        String name,
        String baseUrl,
        String apiKey,
        String providerType,
        String model
) {
}
