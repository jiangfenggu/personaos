package com.personaos.ai.gateway;

import org.springframework.stereotype.Component;

/**
 * 后台手动录入的 AI 中转来源。
 */
@Component
public class ManualGatewaySource implements AiGatewaySource {
    /**
     * 返回该来源类型标识（手工录入）。
     *
     * @return 来源类型常量
     */

    @Override
    public String sourceType() {
        return AiGatewayConstants.SOURCE_MANUAL;
    }
}
