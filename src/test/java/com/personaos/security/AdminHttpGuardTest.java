package com.personaos.security;

import com.personaos.config.AdminProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 验证后台管理令牌缺失拒绝访问、错误拒绝、匹配放行的行为。
 */
class AdminHttpGuardTest {

    private final AdminProperties properties = new AdminProperties();
    private final AdminHttpGuard guard = new AdminHttpGuard(properties);

    @Test
    void rejectsWhenTokenNotConfigured() {
        assertEquals(503, guard.guard("admin").getStatusCode().value());
    }

    @Test
    void rejectsInvalidToken() {
        properties.setToken("admin");

        ResponseEntity<Map<String, Object>> response = guard.guard("wrong");

        assertEquals(403, response.getStatusCode().value());
        assertEquals("ADMIN_TOKEN_INVALID", response.getBody().get("code"));
    }

    @Test
    void allowsMatchingToken() {
        properties.setToken("admin");

        assertNull(guard.guard("admin"));
    }
}
