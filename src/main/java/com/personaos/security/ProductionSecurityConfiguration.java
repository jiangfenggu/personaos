package com.personaos.security;

import com.personaos.config.AdminProperties;
import com.personaos.config.PersonaProperties;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.util.StringUtils;

/** 部署模式缺少访问凭据时停止启动，不依赖管理员记得手工检查。 */
@Configuration
@Profile("prod")
@RequiredArgsConstructor
public class ProductionSecurityConfiguration {
    private final AdminProperties admin;
    private final PersonaProperties persona;

    /**
     * 启动时验证部署模式所需认证配置。
     * @throws IllegalStateException 管理或网关凭据缺失
     */
    @PostConstruct
    public void validate() {
        if (!StringUtils.hasText(admin.getToken())
                || !StringUtils.hasText(persona.getWechat().getInboundToken())) {
            throw new IllegalStateException("prod requires PERSONAOS_ADMIN_TOKEN and PERSONAOS_WECHAT_INBOUND_TOKEN");
        }
    }
}
