package com.personaos.ai.gateway;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 中转候选池持久化入口。
 */
@Service
@RequiredArgsConstructor
public class AiGatewayCandidateStore {

    private final AiGatewayCandidateMapper mapper;

    /**
     * 保存候选记录；同一 URL、key、协议和模型重复出现时只刷新发现信息。
     *
     * @param candidate 候选记录
     * @return 新增或已存在的候选记录
     */
    public AiGatewayCandidate upsert(AiGatewayCandidate candidate) {
        LocalDateTime now = LocalDateTime.now();
        AiGatewayCandidate existing = findByIdentity(candidate.getBaseUrlFingerprint(),
                candidate.getKeyFingerprint(), candidate.getProviderType(), candidate.getModel());
        if (existing != null) {
            existing.setName(candidate.getName());
            existing.setSourceType(candidate.getSourceType());
            existing.setSourceId(candidate.getSourceId());
            existing.setSourceUrl(candidate.getSourceUrl());
            existing.setLastSeenAt(now);
            existing.setUpdatedAt(now);
            mapper.updateById(existing);
            return existing;
        }
        candidate.setStatus(AiGatewayConstants.CANDIDATE_NEW);
        candidate.setFirstSeenAt(now);
        candidate.setLastSeenAt(now);
        candidate.setCreatedAt(now);
        candidate.setUpdatedAt(now);
        mapper.insert(candidate);
        return candidate;
    }

    /**
     * 查询候选记录。
     *
     * @param id 候选 ID
     * @return 候选记录，不存在时返回 null
     */
    public AiGatewayCandidate find(Long id) {
        return mapper.selectById(id);
    }

    /**
     * 查询最近候选。
     *
     * @param limit 最大返回数量
     * @return 候选列表
     */
    public List<AiGatewayCandidate> listRecent(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return mapper.selectList(new LambdaQueryWrapper<AiGatewayCandidate>()
                .orderByDesc(AiGatewayCandidate::getLastSeenAt)
                .last("LIMIT " + safeLimit));
    }

    /**
     * 标记候选进入验证中。
     *
     * @param candidate 候选记录
     */
    public void markValidating(AiGatewayCandidate candidate) {
        candidate.setStatus(AiGatewayConstants.CANDIDATE_VALIDATING);
        candidate.setValidationError(null);
        candidate.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(candidate);
    }

    /**
     * 回填候选验证结果。
     *
     * @param candidate 候选记录
     * @param result 验证结果
     */
    public void markValidationResult(AiGatewayCandidate candidate, GatewayValidationResult result) {
        candidate.setStatus(result.success()
                ? AiGatewayConstants.CANDIDATE_VALID
                : AiGatewayConstants.CANDIDATE_INVALID);
        candidate.setLatencyMs(result.latencyMs());
        candidate.setValidationError(result.error());
        candidate.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(candidate);
    }

    /**
     * 标记候选已晋升。
     *
     * @param candidate 候选记录
     */
    public void markPromoted(AiGatewayCandidate candidate) {
        candidate.setStatus(AiGatewayConstants.CANDIDATE_PROMOTED);
        candidate.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(candidate);
    }
    /**
     * 按 baseUrl/key 指纹查找候选网关。
     *
     * @param baseUrlFingerprint baseUrl 指纹
     * @param keyFingerprint API Key 指纹
     * @return 匹配候选，可能为 {@code null}
     */

    private AiGatewayCandidate findByIdentity(String baseUrlFingerprint, String keyFingerprint,
                                              String providerType, String model) {
        return mapper.selectOne(new LambdaQueryWrapper<AiGatewayCandidate>()
                .eq(AiGatewayCandidate::getBaseUrlFingerprint, baseUrlFingerprint)
                .eq(AiGatewayCandidate::getKeyFingerprint, keyFingerprint)
                .eq(AiGatewayCandidate::getProviderType, providerType)
                .eq(AiGatewayCandidate::getModel, model)
                .last("LIMIT 1"));
    }
}
