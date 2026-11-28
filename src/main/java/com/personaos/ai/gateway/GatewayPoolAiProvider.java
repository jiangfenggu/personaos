package com.personaos.ai.gateway;

import com.personaos.ai.AiCapability;
import com.personaos.ai.AiProvider;
import com.personaos.ai.AiRequest;
import com.personaos.ai.AiRouterService;
import com.personaos.config.PersonaProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/**
 * 数据库动态中转池 AI Provider。
 *
 * <p>它对 {@link AiRouterService} 只暴露一个普通 {@link AiProvider}，内部负责 endpoint 选择、
 * 密钥解密、失败回填和熔断切换。这样业务调用方不需要知道中转池的复杂规则。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GatewayPoolAiProvider implements AiProvider {

    private final PersonaProperties properties;
    private final AiGatewayEndpointStore endpointStore;
    private final GatewayPoolRegistry gatewayPoolRegistry;
    private final OpenAiCompatibleGatewayClient gatewayClient;
    /**
     * 返回提供方名称。
     *
     * @return 提供方标识
     */

    @Override
    public String providerName() {
        return "gateway_pool";
    }
    /**
     * 返回路由器中的路由名。
     *
     * @return 路由常量
     */

    @Override
    public String routeName() {
        return AiRouterService.ROUTE_GATEWAY_POOL;
    }
    /**
     * 返回当前选用候选的模型名。
     *
     * @return 模型标识
     */

    @Override
    public String model() {
        return "dynamic";
    }
    /**
     * 网关池候选默认视为云端。
     *
     * @return 始终为 {@code true}
     */

    @Override
    public boolean cloud() {
        return true;
    }
    /**
     * 返回支持的能力集合。
     *
     * @return 能力集合
     */

    @Override
    public Set<AiCapability> capabilities() {
        return Set.of(AiCapability.CHAT);
    }
    /**
     * 判断池中是否有可服务该请求的候选。
     *
     * @param request AI 请求
     * @return 可处理返回 {@code true}
     */

    @Override
    public boolean supports(AiRequest request) {
        return AiProvider.super.supports(request)
                && properties.getAi().getGatewayPool().isEnabled()
                && endpointStore.hasEnabledEndpoint();
    }
    /**
     * 通过网关池候选执行对话。
     *
     * @param request 统一 AI 请求
     * @return 模型回复
     */

    @Override
    public String chat(AiRequest request) {
        List<GatewayEndpointLease> leases = gatewayPoolRegistry.leasesForRequest();
        RuntimeException lastError = null;
        for (GatewayEndpointLease lease : leases) {
            AiGatewayEndpoint endpoint = lease.endpoint();
            try {
                String reply = gatewayClient.chat(
                        endpoint.getBaseUrl(),
                        lease.apiKey(),
                        endpoint.getModel(),
                        request,
                        timeoutMs(endpoint)
                );
                endpointStore.recordSuccess(endpoint);
                log.info("[AI gateway pool] endpoint={} model={} success", endpoint.getId(), endpoint.getModel());
                return reply;
            } catch (Exception e) {
                endpointStore.recordFailure(endpoint);
                lastError = new RuntimeException("gateway endpoint " + endpoint.getId() + " failed", e);
                log.warn("[AI gateway pool] endpoint={} failed reason={}", endpoint.getId(), e.getMessage());
            }
        }
        if (lastError != null) {
            throw lastError;
        }
        throw new IllegalStateException("AI 中转池没有可用 endpoint");
    }
    /**
     * 执行内部方法 timeoutMs。
     *
     * @param endpoint 参数
     * @return 返回值
     */

    private int timeoutMs(AiGatewayEndpoint endpoint) {
        if (endpoint.getTimeoutMs() != null && endpoint.getTimeoutMs() > 0) {
            return endpoint.getTimeoutMs();
        }
        Integer configured = properties.getAi().getGatewayPool().getDefaultTimeoutMs();
        return configured == null || configured <= 0 ? 30000 : configured;
    }
}
