package com.personaos.ai;

/**
 * 请求隐私级别。
 *
 * <p>决定内容是否允许离开本地环境，以及应按何种敏感度处理。路由器会结合该级别
 * 与 {@link QualityTier} 选择合适的 {@link AiProvider}。</p>
 */
public enum PrivacyLevel {
    /** 可公开：内容不包含敏感信息。 */
    PUBLIC,
    /** 默认私有：允许云端，但应按私密数据处理。 */
    PRIVATE,
    /** 敏感：应优先本地或严格受控的云端路由。 */
    SENSITIVE
}
