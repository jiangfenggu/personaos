package com.personaos.feishu;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lark.oapi.event.EventDispatcher;
import com.lark.oapi.service.im.ImService;
import com.lark.oapi.service.im.v1.model.P2MessageReceiveV1;
import com.personaos.channel.InboundMessageService;
import com.personaos.config.PersonaProperties;
import com.personaos.model.IncomingMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** HTTP 和 WebSocket 共用官方事件解析器及统一入站转换，不重复实现两条任务接收路径。 */
@Service
@RequiredArgsConstructor
public class FeishuInboundService {
  private final PersonaProperties properties;
  private final InboundMessageService inbound;
  private final ObjectMapper json;
  private volatile EventDispatcher dispatcher;

  public EventDispatcher dispatcher() {
    if (dispatcher == null)
      synchronized (this) {
        if (dispatcher == null)
          dispatcher =
              EventDispatcher.newBuilder(
                      properties.getFeishu().getVerificationToken(),
                      properties.getFeishu().getEncryptKey())
                  .onP2MessageReceiveV1(
                      new ImService.P2MessageReceiveV1Handler() {
                        @Override
                        public void handle(P2MessageReceiveV1 event) throws Exception {
                          accept(event);
                        }
                      })
                  .build();
      }
    return dispatcher;
  }

  public String accept(P2MessageReceiveV1 event) throws Exception {
    var data = event.getEvent();
    if (data == null
        || data.getMessage() == null
        || data.getSender() == null
        || !"user".equals(data.getSender().getSenderType())) return null;
    var message = data.getMessage();
    if (!"text".equals(message.getMessageType())) return null;
    String sender = data.getSender().getSenderId().getOpenId();
    boolean group = "group".equals(message.getChatType());
    return inbound.accept(
        IncomingMessage.builder()
            .channel("FEISHU")
            .fromId(sender)
            .fromName(sender)
            .content(json.readTree(message.getContent()).path("text").asText(""))
            .isGroup(group)
            .groupId(group ? message.getChatId() : null)
            .timestamp(Long.valueOf(message.getCreateTime()))
            .externalMessageId(message.getMessageId())
            .externalEventId(event.getHeader().getEventId())
            .build());
  }
}
