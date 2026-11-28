package com.personaos.memory.longterm.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SensitiveMemoryFilterTest {

    private final SensitiveMemoryFilter filter = new SensitiveMemoryFilter();

    @Test
    void rejectsSecretsAndHighRiskPersonalData() {
        assertFalse(filter.evaluate("记住我的密码是 abc123").allowed());
        assertFalse(filter.evaluate("api_key=sk-test-token").allowed());
        assertFalse(filter.evaluate("我的身份证是 11010519491231002X").allowed());
    }

    @Test
    void allowsOrdinaryPreference() {
        assertTrue(filter.evaluate("以后回复我简短一点").allowed());
    }

    @Test
    void redactsEvidencePreview() {
        String redacted = filter.redact("password=abc123 and id 11010519491231002X");

        assertTrue(redacted.contains("[REDACTED]"));
        assertFalse(redacted.contains("abc123"));
    }
}
