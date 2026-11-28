package com.personaos.owner;

import com.personaos.config.PersonaProperties;
import com.personaos.model.IncomingMessage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnerIdentityServiceTest {

    private final PersonaProperties properties = new PersonaProperties();
    private final OwnerIdentityService service = new OwnerIdentityService(properties);

    @Test
    void resolvesConfiguredOwnerIdentityByChannel() {
        properties.getOwner().getIdentities().put("WECHAT", "wechat-owner");
        properties.getOwner().getIdentities().put("telegram", "telegram-owner");

        assertEquals("wechat-owner", service.ownerIdFor("wechat"));
        assertEquals("telegram-owner", service.ownerIdFor("TELEGRAM"));
    }

    @Test
    void fallsBackToLegacyWechatOwnerId() {
        properties.getWechat().setOwnerId("legacy-owner");

        assertEquals("legacy-owner", service.ownerIdFor("WECHAT"));
    }

    @Test
    void detectsOwnerMessage() {
        properties.getOwner().getIdentities().put("FEISHU", "feishu-owner");
        IncomingMessage message = IncomingMessage.builder()
                .channel("FEISHU")
                .fromId("feishu-owner")
                .content("y draft1")
                .build();

        assertTrue(service.isOwner(message));
    }

    @Test
    void returnsNullForUnconfiguredNonWechatChannel() {
        assertNull(service.ownerIdFor("TELEGRAM"));
        assertFalse(service.isOwner(IncomingMessage.builder()
                .channel("TELEGRAM")
                .fromId("someone")
                .build()));
    }
}
