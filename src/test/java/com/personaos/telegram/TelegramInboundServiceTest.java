package com.personaos.telegram;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.channel.InboundMessageService;
import com.personaos.model.IncomingMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TelegramInboundServiceTest {
  @Test
  void preservesEventIdentityAndGroupInsteadOfTurningGroupIntoPrivateConversation()
      throws Exception {
    var inbound = mock(InboundMessageService.class);
    var service = new TelegramInboundService(inbound);
    service.accept(
        new ObjectMapper()
            .readTree(
                "{\"update_id\":45,\"message\":{\"message_id\":7,\"date\":1800000000,\"text\":\"hello\",\"from\":{\"id\":12,\"first_name\":\"A\"},\"chat\":{\"id\":-99,\"type\":\"group\"}}}"));
    var message = ArgumentCaptor.forClass(IncomingMessage.class);
    verify(inbound).accept(message.capture());
    assertTrue(message.getValue().isGroup());
    assertEquals("-99", message.getValue().getGroupId());
    assertEquals("45", message.getValue().getExternalEventId());
    assertEquals("-99:7", message.getValue().getExternalMessageId());
  }
}
