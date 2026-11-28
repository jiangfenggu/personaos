package com.personaos.channel;

import static org.junit.jupiter.api.Assertions.*;

import com.personaos.model.IncomingMessage;
import org.junit.jupiter.api.Test;

class ConversationKeyTest {
  @Test
  void platformOwnerAndGroupAreSeparateNamespaces() {
    var message = IncomingMessage.builder().fromId("same-id").channel("WECHAT").build();
    String original = ConversationKey.of("owner", message);
    assertEquals(original, ConversationKey.of("owner", message));
    assertNotEquals(original, ConversationKey.of("other-owner", message));
    message.setChannel("TELEGRAM");
    assertNotEquals(original, ConversationKey.of("owner", message));
    message.setChannel("WECHAT");
    message.setGroup(true);
    message.setGroupId("same-id");
    assertNotEquals(original, ConversationKey.of("owner", message));
  }
}
