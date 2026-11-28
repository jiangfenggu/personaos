package com.personaos.ai;

import com.personaos.ai.gateway.OpenAiCompatibleGatewayClient;
import com.personaos.config.PersonaProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Set;

/**
 * 智谱 GLM 聊天模型 Provider。
 *
 * <p>智谱 GLM 提供 OpenAI-compatible 形式的聊天接口，本实现复用统一兼容客户端。
 * 该 Provider 是国内中文模型备选；API Key 为空时不会参与路由。</p>
 */
@Service
@RequiredArgsConstructor
public class GlmProvider implements AiProvider {

    private final PersonaProperties properties;
    private final OpenAiCompatibleGatewayClient client;

    /**
     * {@inheritDoc}
     */
    @Override
    public String providerName() {
        return "glm";
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String routeName() {
        return AiRouterService.ROUTE_GLM;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String model() {
        return properties.getAi().getGlm().getModel();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean cloud() {
        return true;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Set<AiCapability> capabilities() {
        return Set.of(AiCapability.CHAT);
    }

    /**
     * 判断 GLM 配置是否足以处理本次请求。
     *
     * <p>除接口默认的云端/能力判断外，还要求 API Key、基础地址和模型名都已配置。</p>
     *
     * @param request AI 请求
     * @return 配置完整且请求允许云端时返回 true
     */
    @Override
    public boolean supports(AiRequest request) {
        var cfg = properties.getAi().getGlm();
        return AiProvider.super.supports(request)
                && StringUtils.hasText(cfg.getApiKey())
                && StringUtils.hasText(cfg.getBaseUrl())
                && StringUtils.hasText(cfg.getModel());
    }

    /**
     * 调用智谱 GLM 的 OpenAI-compatible 聊天接口。
     *
     * @param request AI 请求
     * @return GLM 模型回复文本
     */
    @Override
    public String chat(AiRequest request) {
        var cfg = properties.getAi().getGlm();
        return client.chat(cfg.getBaseUrl(), cfg.getApiKey(), cfg.getModel(),
                request, safeTimeout(cfg.getTimeoutMs()));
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
