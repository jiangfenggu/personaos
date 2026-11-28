package com.personaos.ai.gateway;

import com.personaos.ai.AiRequest;
import com.personaos.config.PersonaProperties;
import com.personaos.security.SecretCryptoService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * AI 中转候选验证器。
 *
 * <p>候选进入生产池之前必须先通过一次真实的 OpenAI-compatible 调用验证。这样未来爬虫发现的
 * endpoint 不会在未经验证时直接污染运行时中转池。</p>
 */
@Service
@RequiredArgsConstructor
public class GatewayCandidateValidator {

    private final SecretCryptoService secretCryptoService;
    private final OpenAiCompatibleGatewayClient gatewayClient;
    private final PersonaProperties properties;

    /**
     * 验证候选是否可完成一次 chat 调用。
     *
     * @param candidate 候选记录
     * @return 验证结果
     */
    public GatewayValidationResult validate(AiGatewayCandidate candidate) {
        if (!AiGatewayConstants.PROVIDER_OPENAI_COMPATIBLE.equals(candidate.getProviderType())) {
            return GatewayValidationResult.failed("暂不支持的中转协议类型: " + candidate.getProviderType());
        }
        long start = System.nanoTime();
        try {
            String apiKey = secretCryptoService.decrypt(candidate.getApiKeyCiphertext());
            gatewayClient.chat(
                    candidate.getBaseUrl(),
                    apiKey,
                    candidate.getModel(),
                    AiRequest.cloudChat("你是一个连通性检测器。", "回复 ok"),
                    defaultTimeoutMs()
            );
            int latencyMs = (int) ((System.nanoTime() - start) / 1_000_000);
            return GatewayValidationResult.ok(latencyMs);
        } catch (Exception e) {
            return GatewayValidationResult.failed(e.getMessage());
        }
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
}
