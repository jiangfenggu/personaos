package com.personaos.ai.gateway;

/**
 * 中转候选验证结果。
 *
 * @param success 是否验证通过
 * @param latencyMs 调用耗时，单位毫秒
 * @param error 验证失败原因
 */
public record GatewayValidationResult(boolean success, int latencyMs, String error) {

    /**
     * 构造成功结果。
     *
     * @param latencyMs 调用耗时，单位毫秒
     * @return 验证结果
     */
    public static GatewayValidationResult ok(int latencyMs) {
        return new GatewayValidationResult(true, latencyMs, null);
    }

    /**
     * 构造失败结果。
     *
     * @param error 失败原因
     * @return 验证结果
     */
    public static GatewayValidationResult failed(String error) {
        return new GatewayValidationResult(false, 0, error);
    }
}
