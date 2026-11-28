package com.personaos.ai;

import com.personaos.ai.gateway.OpenAiCompatibleGatewayClient;
import com.personaos.config.PersonaProperties;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * OpenAI 官方聊天模型 Provider。
 *
 * <p>OpenAI 的 chat completions 接口与项目现有中转池客户端兼容，因此这里复用 {@link OpenAiCompatibleGatewayClient}。API Key
 * 为空时自动从路由候选中跳过。
 */
@Service
@RequiredArgsConstructor
public class OpenAiProvider implements AiProvider {

  private final PersonaProperties properties;
  private final OpenAiCompatibleGatewayClient client;

  /** {@inheritDoc} */
  @Override
  public String providerName() {
    return "openai";
  }

  /** {@inheritDoc} */
  @Override
  public String routeName() {
    return AiRouterService.ROUTE_OPENAI;
  }

  /** {@inheritDoc} */
  @Override
  public String model() {
    return properties.getAi().getOpenai().getModel();
  }

  /** {@inheritDoc} */
  @Override
  public boolean cloud() {
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public Set<AiCapability> capabilities() {
    return Set.of(AiCapability.CHAT);
  }

  /**
   * 判断 OpenAI 配置是否足以处理本次请求。
   *
   * <p>除接口默认的云端/能力判断外，还要求 API Key、基础地址和模型名都已配置。
   *
   * @param request AI 请求
   * @return 配置完整且请求允许云端时返回 true
   */
  @Override
  public boolean supports(AiRequest request) {
    var cfg = properties.getAi().getOpenai();
    return AiProvider.super.supports(request)
        && StringUtils.hasText(cfg.getApiKey())
        && StringUtils.hasText(cfg.getBaseUrl())
        && StringUtils.hasText(cfg.getModel());
  }

  /**
   * 调用 OpenAI-compatible 聊天接口。
   *
   * @param request AI 请求
   * @return OpenAI 模型回复文本
   */
  @Override
  public String chat(AiRequest request) {
    var cfg = properties.getAi().getOpenai();
    return client.chat(
        cfg.getBaseUrl(),
        cfg.getApiKey(),
        cfg.getModel(),
        request,
        safeTimeout(cfg.getTimeoutMs()));
  }

  @Override
  public AiCompletion complete(AiRequest request) {
    var cfg = properties.getAi().getOpenai();
    return client.complete(
        cfg.getBaseUrl(),
        cfg.getApiKey(),
        cfg.getModel(),
        request,
        safeTimeout(cfg.getTimeoutMs()));
  }

  /**
   * 归一化超时时间。
   *
   * @param timeoutMs 配置的超时时间
   * @return 可用于 HTTP 客户端的超时时间
   */
  private int safeTimeout(Integer timeoutMs) {
    return timeoutMs == null || timeoutMs <= 0 ? 60000 : timeoutMs;
  }
}
