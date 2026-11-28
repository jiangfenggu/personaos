package com.personaos.ai.gateway;

import com.personaos.security.SecretCryptoService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * AI 中转候选统一导入服务。
 *
 * <p>所有来源都必须通过本服务写入候选池。这样未来接入爬虫时，只新增来源 Adapter，
 * 不需要直接操作数据库表，也不需要修改运行时 AI 路由。</p>
 */
@Service
@RequiredArgsConstructor
public class AiGatewayIngestionService {

    private final AiGatewayCandidateStore candidateStore;
    private final SecretCryptoService secretCryptoService;

    /**
     * 导入一个中转候选。
     *
     * @param request 导入请求
     * @return 新增或刷新的候选记录
     */
    public AiGatewayCandidate ingest(AiGatewayIngestionRequest request) {
        validate(request);
        String baseUrl = normalizeBaseUrl(request.baseUrl());
        String providerType = StringUtils.hasText(request.providerType())
                ? request.providerType().trim().toUpperCase(Locale.ROOT)
                : AiGatewayConstants.PROVIDER_OPENAI_COMPATIBLE;
        String sourceType = StringUtils.hasText(request.sourceType())
                ? request.sourceType().trim().toUpperCase(Locale.ROOT)
                : AiGatewayConstants.SOURCE_MANUAL;

        AiGatewayCandidate candidate = AiGatewayCandidate.builder()
                .sourceType(sourceType)
                .sourceId(trimToNull(request.sourceId()))
                .sourceUrl(trimToNull(request.sourceUrl()))
                .name(trimToNull(request.name()))
                .baseUrl(baseUrl)
                .baseUrlFingerprint(secretCryptoService.fingerprint(baseUrl.toLowerCase(Locale.ROOT)))
                .apiKeyCiphertext(secretCryptoService.encrypt(request.apiKey().trim()))
                .keyFingerprint(secretCryptoService.fingerprint(request.apiKey().trim()))
                .providerType(providerType)
                .model(request.model().trim())
                .build();
        return candidateStore.upsert(candidate);
    }
    /**
     * 校验参数合法性。
     *
     * @param request 参数
     */

    private void validate(AiGatewayIngestionRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("中转导入请求不能为空");
        }
        if (!StringUtils.hasText(request.baseUrl())) {
            throw new IllegalArgumentException("中转 baseUrl 不能为空");
        }
        if (!StringUtils.hasText(request.apiKey())) {
            throw new IllegalArgumentException("中转 apiKey 不能为空");
        }
        if (!StringUtils.hasText(request.model())) {
            throw new IllegalArgumentException("中转 model 不能为空");
        }
    }
    /**
     * 规范化输入值（BaseUrl）。
     *
     * @param raw 参数
     * @return 返回值
     */

    private String normalizeBaseUrl(String raw) {
        String value = raw.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
    /**
     * 裁剪字符串（ToNull）。
     *
     * @param value 参数
     * @return 返回值
     */

    private String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
