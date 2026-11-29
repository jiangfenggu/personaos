package com.personaos.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 后台管理 HTTP 入口配置。
 *
 * <p>PersonaOS 目前没有接入完整登录态或 Spring Security，因此内部控制台类接口统一先用
 * 一个明确的管理令牌保护。令牌为空时，受保护接口返回 503，不做默认放行。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.admin")
public class AdminProperties {

    /** 后台管理令牌，对应请求头 X-PersonaOS-Admin-Token。 */
    private String token = "";

    /** Explicit development convenience; startup and per-request checks require a direct loopback connection. */
    private boolean localAccessEnabled = false;
}
