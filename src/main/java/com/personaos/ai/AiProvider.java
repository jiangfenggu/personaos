package com.personaos.ai;

import java.util.Set;

/**
 * AI 模型供应方统一接口。
 *
 * <p>业务代码只依赖本接口，不直接依赖 OpenAI、Claude、Gemini、GLM、DeepSeek 或本地 Ollama 的具体协议。每个 Provider 自己判断配置是否完整，并通过
 * {@link #supports(AiRequest)} 决定是否参与本次路由。
 */
public interface AiProvider {

  /**
   * 返回供应方稳定名称。
   *
   * @return 供应方名称，例如 {@code openai}、{@code claude}、{@code ollama}
   */
  String providerName();

  /**
   * 返回路由名称。
   *
   * @return 写入日志和调用结果的路由名
   */
  String routeName();

  /**
   * 返回当前配置的模型名称。
   *
   * @return 模型名称
   */
  String model();

  /**
   * 判断该 Provider 是否会调用云端。
   *
   * @return 云端模型返回 true，本地模型返回 false
   */
  boolean cloud();

  /**
   * 返回 Provider 支持的能力集合。
   *
   * @return 能力集合，例如聊天、嵌入
   */
  Set<AiCapability> capabilities();

  /**
   * 判断该 Provider 是否支持当前请求。
   *
   * <p>默认逻辑要求 Provider 支持聊天能力，并且当请求禁止云端时只允许本地 Provider。 具体 Provider 应继续叠加 API
   * Key、baseUrl、模型名等配置完整性检查。
   *
   * @param request AI 请求
   * @return 支持本次请求时返回 true
   */
  default boolean supports(AiRequest request) {
    return capabilities().contains(AiCapability.CHAT) && (request.allowCloud() || !cloud());
  }

  /**
   * 执行一次聊天请求。
   *
   * @param request AI 请求
   * @return 模型回复文本
   */
  String chat(AiRequest request);

  /** 兼容只返回文本的 Provider；支持用量的适配器覆盖此方法，业务仍只调用 Router。 */
  default AiCompletion complete(AiRequest request) {
    return new AiCompletion(chat(request), null, null);
  }
}
