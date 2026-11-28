package com.personaos.ai;

import java.util.Map;

/**
 * 一次 AI 调用请求的统一载荷。
 *
 * <p>封装任务上下文、提示词、隐私与质量偏好以及是否允许上云等信息，
 * 供 {@link AiProvider} 与路由器使用。构造时会对空的隐私级别、质量档位与
 * 元数据进行默认值填充。</p>
 *
 * @param taskId 关联任务 ID，可为空
 * @param agentName 发起请求的 Agent 名称，可为空
 * @param systemPrompt 系统提示词
 * @param userMessage 用户消息正文
 * @param privacyLevel 隐私级别，默认为 {@link PrivacyLevel#PRIVATE}
 * @param qualityTier 质量档位，默认为 {@link QualityTier#BALANCED}
 * @param allowCloud 是否允许走云端提供方
 * @param metadata 附加元数据，不可变拷贝
 */
public record AiRequest(
        String taskId,
        String agentName,
        String systemPrompt,
        String userMessage,
        PrivacyLevel privacyLevel,
        QualityTier qualityTier,
        boolean allowCloud,
        Map<String, String> metadata
) {
    /**
     * 规范化构造参数：为空的隐私、质量与元数据填入安全默认值。
     */
    public AiRequest {
        privacyLevel = privacyLevel == null ? PrivacyLevel.PRIVATE : privacyLevel;
        qualityTier = qualityTier == null ? QualityTier.BALANCED : qualityTier;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    /**
     * 构造一条允许上云的默认私有对话请求。
     *
     * @param systemPrompt 系统提示词
     * @param userMessage 用户消息
     * @return 预填隐私与质量默认值的请求
     */
    public static AiRequest cloudChat(String systemPrompt, String userMessage) {
        return new AiRequest(null, null, systemPrompt, userMessage,
                PrivacyLevel.PRIVATE, QualityTier.BALANCED, true, Map.of());
    }
}
