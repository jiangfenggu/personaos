package com.personaos.approval.service;

import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OwnerCommandDetectorTest {

    private final OwnerIdentityService ownerIdentityService = mock(OwnerIdentityService.class);
    private final OwnerCommandDetector detector = new OwnerCommandDetector(ownerIdentityService);

    @Test
    void detectsOwnerApprovalCommand() {
        IncomingMessage message = IncomingMessage.builder()
                .channel("TELEGRAM")
                .fromId("owner")
                .content("y draft1")
                .build();
        when(ownerIdentityService.isOwner(message)).thenReturn(true);

        assertTrue(detector.isOwnerCommand(message));
    }

    @Test
    void ignoresNonOwnerCommandLikeText() {
        IncomingMessage message = IncomingMessage.builder()
                .channel("WECHAT")
                .fromId("friend")
                .content("y draft1")
                .build();
        when(ownerIdentityService.isOwner(message)).thenReturn(false);

        assertFalse(detector.isOwnerCommand(message));
    }

    @Test
    void ignoresOwnerTextThatIsNotApprovalCommand() {
        IncomingMessage message = IncomingMessage.builder()
                .channel("WECHAT")
                .fromId("owner")
                .content("hello")
                .build();
        when(ownerIdentityService.isOwner(message)).thenReturn(true);

        assertFalse(detector.isOwnerCommand(message));
    }
}
