package com.personaos.channel;

import com.personaos.approval.service.OwnerCommandDetector;
import com.personaos.infra.ApiProblemException;
import com.personaos.model.IncomingMessage;
import com.personaos.model.enums.MessageType;
import com.personaos.runtime.TaskQueue;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 平台适配器认证成功后才调用。业务安全过滤在 Worker 中再次执行，传输认证不能代替内容策略。 */
@Service
@RequiredArgsConstructor
public class InboundMessageService {
  private final TaskQueue queue;
  private final OwnerCommandDetector commands;

  public String accept(IncomingMessage message) {
    if (message.getFromId() == null
        || message.getFromId().isBlank()
        || message.getContent() == null
        || message.getContent().isBlank()
        || message.getContent().length() > 16000)
      throw ApiProblemException.invalid("入站消息缺少发送者或正文无效");
    message.setType(MessageType.TEXT);
    message.setReceivedAt(LocalDateTime.now());
    return queue.submitInbound(message, commands.isOwnerCommand(message));
  }
}
