package com.personaos.ai.gateway;

/**
 * AI 中转来源 Interface。
 *
 * <p>手动录入、批量导入和未来爬虫发现都应该实现这个 Interface，并把结果交给
 * {@link AiGatewayIngestionService}。运行时 AI 调用不关心来源细节。</p>
 */
public interface AiGatewaySource {

    /**
     * 来源类型。
     *
     * @return 来源类型，例如 MANUAL 或 CRAWLER
     */
    String sourceType();
}
