package com.personaos.security;

import com.personaos.config.PersonaProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 验证敏感密钥加密服务。
 */
class SecretCryptoServiceTest {

    @Test
    void encryptsAndDecryptsSecretWithoutKeepingPlaintext() {
        PersonaProperties properties = new PersonaProperties();
        properties.getSecrets().setMasterKey("test-master-key");
        SecretCryptoService service = new SecretCryptoService(properties);

        String encrypted = service.encrypt("sk-test");

        assertNotEquals("sk-test", encrypted);
        assertEquals("sk-test", service.decrypt(encrypted));
    }

    @Test
    void fingerprintIsStable() {
        PersonaProperties properties = new PersonaProperties();
        properties.getSecrets().setMasterKey("test-master-key");
        SecretCryptoService service = new SecretCryptoService(properties);

        assertEquals(service.fingerprint("value"), service.fingerprint("value"));
    }
}
