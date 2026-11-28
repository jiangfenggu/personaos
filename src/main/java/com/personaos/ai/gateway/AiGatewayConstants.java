package com.personaos.ai.gateway;

/**
 * AI 中转池状态常量。
 */
public final class AiGatewayConstants {

    public static final String SOURCE_MANUAL = "MANUAL";
    public static final String SOURCE_CRAWLER = "CRAWLER";
    public static final String PROVIDER_OPENAI_COMPATIBLE = "OPENAI_COMPATIBLE";

    public static final String CANDIDATE_NEW = "NEW";
    public static final String CANDIDATE_VALIDATING = "VALIDATING";
    public static final String CANDIDATE_VALID = "VALID";
    public static final String CANDIDATE_INVALID = "INVALID";
    public static final String CANDIDATE_PROMOTED = "PROMOTED";

    public static final String CIRCUIT_CLOSED = "CLOSED";
    public static final String CIRCUIT_OPEN = "OPEN";
    public static final String CIRCUIT_HALF_OPEN = "HALF_OPEN";

    public static final String TRUST_LOW = "LOW";
    public static final String VALIDATION_VALID = "VALID";
    public static final String VALIDATION_UNKNOWN = "UNKNOWN";
    /**
     * 常量类私有构造，禁止实例化。
     */

    private AiGatewayConstants() {
    }
}
