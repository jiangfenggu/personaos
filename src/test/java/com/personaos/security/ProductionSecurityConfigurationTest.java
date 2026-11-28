package com.personaos.security;

import com.personaos.config.AdminProperties;
import com.personaos.config.PersonaProperties;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 部署模式不得带着缺失的认证配置启动。 */
class ProductionSecurityConfigurationTest {
    @Test
    void bothCredentialsAreRequired() {
        var admin = new AdminProperties();
        var persona = new PersonaProperties();
        var configuration = new ProductionSecurityConfiguration(admin, persona);
        assertThrows(IllegalStateException.class, configuration::validate);
        admin.setToken("admin");
        assertThrows(IllegalStateException.class, configuration::validate);
        persona.getWechat().setInboundToken("gateway");
        assertDoesNotThrow(configuration::validate);
    }
}
