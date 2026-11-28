package com.personaos.ai.gateway;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.config.PersonaProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 中转生产池持久化入口。
 */
@Service
@RequiredArgsConstructor
public class AiGatewayEndpointStore {

    private final AiGatewayEndpointMapper mapper;
    private final PersonaProperties properties;

    /**
     * 晋升验证通过的候选到生产池。
     *
     * @param candidate 已验证候选
     * @return 生产 endpoint
     */
    public AiGatewayEndpoint promote(AiGatewayCandidate candidate) {
        AiGatewayEndpoint existing = findByIdentity(candidate.getBaseUrlFingerprint(),
                candidate.getKeyFingerprint(), candidate.getProviderType(), candidate.getModel());
        if (existing != null) {
            return existing;
        }
        LocalDateTime now = LocalDateTime.now();
        AiGatewayEndpoint endpoint = AiGatewayEndpoint.builder()
                .sourceCandidateId(candidate.getId())
                .sourceType(candidate.getSourceType())
                .name(candidate.getName())
                .baseUrl(candidate.getBaseUrl())
                .baseUrlFingerprint(candidate.getBaseUrlFingerprint())
                .apiKeyCiphertext(candidate.getApiKeyCiphertext())
                .keyFingerprint(candidate.getKeyFingerprint())
                .providerType(candidate.getProviderType())
                .model(candidate.getModel())
                .enabled(true)
                .weight(1)
                .priority(100)
                .timeoutMs(defaultTimeoutMs())
                .failureCount(0)
                .successCount(0)
                .circuitStatus(AiGatewayConstants.CIRCUIT_CLOSED)
                .trustLevel(AiGatewayConstants.TRUST_LOW)
                .validationStatus(AiGatewayConstants.VALIDATION_VALID)
                .lastValidatedAt(now)
                .createdAt(now)
                .updatedAt(now)
                .build();
        mapper.insert(endpoint);
        return endpoint;
    }

    /**
     * 查询 endpoint。
     *
     * @param id endpoint ID
     * @return endpoint，不存在时返回 null
     */
    public AiGatewayEndpoint find(Long id) {
        return mapper.selectById(id);
    }

    /**
     * 查询所有 endpoint。
     *
     * @param limit 最大返回数量
     * @return endpoint 列表
     */
    public List<AiGatewayEndpoint> list(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return mapper.selectList(new LambdaQueryWrapper<AiGatewayEndpoint>()
                .orderByAsc(AiGatewayEndpoint::getPriority)
                .orderByDesc(AiGatewayEndpoint::getUpdatedAt)
                .last("LIMIT " + safeLimit));
    }

    /**
     * 查询启用的 endpoint。
     *
     * @return 启用列表
     */
    public List<AiGatewayEndpoint> listEnabled() {
        return mapper.selectList(new LambdaQueryWrapper<AiGatewayEndpoint>()
                .eq(AiGatewayEndpoint::getEnabled, true)
                .orderByAsc(AiGatewayEndpoint::getPriority));
    }

    /**
     * 判断生产池是否存在启用 endpoint。
     *
     * @return true 表示存在
     */
    public boolean hasEnabledEndpoint() {
        return mapper.selectCount(new LambdaQueryWrapper<AiGatewayEndpoint>()
                .eq(AiGatewayEndpoint::getEnabled, true)) > 0;
    }

    /**
     * 启用或禁用 endpoint。
     *
     * @param id endpoint ID
     * @param enabled 是否启用
     * @return true 表示更新成功
     */
    public boolean setEnabled(Long id, boolean enabled) {
        AiGatewayEndpoint endpoint = mapper.selectById(id);
        if (endpoint == null) {
            return false;
        }
        endpoint.setEnabled(enabled);
        endpoint.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(endpoint);
        return true;
    }

    /**
     * 更新 endpoint 运行时策略。
     *
     * @param id endpoint ID
     * @param enabled 是否启用；为空时不更新
     * @param weight 权重；为空时不更新
     * @param priority 优先级；为空时不更新
     * @param timeoutMs 超时时间；为空时不更新
     * @return true 表示更新成功
     */
    public boolean updateSettings(Long id, Boolean enabled, Integer weight, Integer priority, Integer timeoutMs) {
        AiGatewayEndpoint endpoint = mapper.selectById(id);
        if (endpoint == null) {
            return false;
        }
        if (enabled != null) {
            endpoint.setEnabled(enabled);
        }
        if (weight != null) {
            endpoint.setWeight(Math.max(1, weight));
        }
        if (priority != null) {
            endpoint.setPriority(Math.max(0, priority));
        }
        if (timeoutMs != null) {
            endpoint.setTimeoutMs(Math.max(1000, Math.min(timeoutMs, 120000)));
        }
        endpoint.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(endpoint);
        return true;
    }

    /**
     * 删除 endpoint。
     *
     * @param id endpoint ID
     * @return true 表示删除成功
     */
    public boolean delete(Long id) {
        return mapper.deleteById(id) > 0;
    }

    /**
     * 记录成功调用，并关闭熔断。
     *
     * <p>数据库端原子自增，并发的成功/失败记录不会互相丢更新。</p>
     *
     * @param endpoint endpoint
     */
    public void recordSuccess(AiGatewayEndpoint endpoint) {
        mapper.recordSuccessAtomically(endpoint.getId());
    }

    /**
     * 记录失败调用，并在达到阈值后打开熔断。
     *
     * <p>失败自增用 {@code UPDATE ... RETURNING} 原子完成；开熔断也是条件 UPDATE
     * （failure_count 仍达标才置 OPEN），与并发的成功清零不冲突。</p>
     *
     * @param endpoint endpoint
     */
    public void recordFailure(AiGatewayEndpoint endpoint) {
        Integer failures = mapper.recordFailureAtomically(endpoint.getId());
        if (failures == null) {
            return;
        }
        if (failures >= failureThreshold()) {
            mapper.openCircuitIfThresholdReached(endpoint.getId(), failureThreshold(), circuitOpenSeconds());
        }
    }
    /**
     * 按 baseUrl/key 指纹查找网关端点。
     *
     * @param baseUrlFingerprint baseUrl 指纹
     * @param keyFingerprint API Key 指纹
     * @return 匹配端点，可能为 {@code null}
     */

    private AiGatewayEndpoint findByIdentity(String baseUrlFingerprint, String keyFingerprint,
                                             String providerType, String model) {
        return mapper.selectOne(new LambdaQueryWrapper<AiGatewayEndpoint>()
                .eq(AiGatewayEndpoint::getBaseUrlFingerprint, baseUrlFingerprint)
                .eq(AiGatewayEndpoint::getKeyFingerprint, keyFingerprint)
                .eq(AiGatewayEndpoint::getProviderType, providerType)
                .eq(AiGatewayEndpoint::getModel, model)
                .last("LIMIT 1"));
    }
    /**
     * 执行内部方法 defaultTimeoutMs。
     *
     * @return 返回值
     */

    private int defaultTimeoutMs() {
        Integer value = properties.getAi().getGatewayPool().getDefaultTimeoutMs();
        return value == null || value <= 0 ? 30000 : value;
    }
    /**
     * 执行内部方法 failureThreshold。
     *
     * @return 返回值
     */

    private int failureThreshold() {
        Integer value = properties.getAi().getGatewayPool().getFailureThreshold();
        return value == null || value <= 0 ? 3 : value;
    }
    /**
     * 执行内部方法 circuitOpenSeconds。
     *
     * @return 返回值
     */

    private int circuitOpenSeconds() {
        Integer value = properties.getAi().getGatewayPool().getCircuitOpenSeconds();
        return value == null || value <= 0 ? 120 : value;
    }
}
