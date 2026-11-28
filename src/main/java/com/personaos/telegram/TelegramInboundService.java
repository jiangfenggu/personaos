package com.personaos.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.personaos.channel.InboundMessageService;
import com.personaos.model.IncomingMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Telegram update_id 去重，message_id 与 chat_id 组合标识消息；编辑/非文本事件不伪装成新聊天。 */
@Service
@RequiredArgsConstructor
public class TelegramInboundService {
  private final InboundMessageService inbound;

  public String accept(JsonNode update) {
    if (!update.path("update_id").isIntegralNumber())
      throw new IllegalArgumentException("Telegram update_id missing");
    var message = update.path("message");
    if (!message.isObject()
        || !message.path("text").isTextual()
        || message.path("from").path("is_bot").asBoolean(false)) return null;
    String chat = message.path("chat").path("id").asText("");
    boolean group = !"private".equals(message.path("chat").path("type").asText());
    return inbound.accept(
        IncomingMessage.builder()
            .channel("TELEGRAM")
            .fromId(message.path("from").path("id").asText(""))
            .fromName(message.path("from").path("first_name").asText("Telegram"))
            .content(message.path("text").asText())
            .isGroup(group)
            .groupId(group ? chat : null)
            .externalEventId(update.path("update_id").asText())
            .externalMessageId(chat + ":" + message.path("message_id").asText())
            .timestamp(message.path("date").asLong() * 1000)
            .build());
  }
}
