package com.personaos.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.model.IncomingMessage;
import com.personaos.model.enums.MessageType;
import com.personaos.runtime.TaskQueue;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.RiskLevel;
import com.personaos.social.SocialMessageHandler;
import java.time.LocalDateTime;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 社交回复 Agent。
 *
 * <p>它是第一轮 Agent lane 迁移的唯一真实实现，负责把 {@code SOCIAL_REPLY} 任务转换为 {@link IncomingMessage}，再交给 {@link
 * SocialMessageHandler} 完成安全、认知、AI 草稿和审批挂起流程。
 *
 * <p>注意：这里仍复用当前社交回复主链路，不引入 Research、Content、 Execution 的真实业务。后续新增 Agent 时应实现 {@link AgentWorker}，
 * 而不是继续扩大 {@code TaskWorker} 中的任务类型分支。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SocialAgentWorker implements AgentWorker {

  private static final AgentDescriptor DESCRIPTOR =
      new AgentDescriptor(
          "social",
          "social",
          Set.of(TaskTypes.SOCIAL_REPLY),
          2,
          RiskLevel.L2_GENERATE_DRAFT,
          true,
          Set.of("conversation"));

  private final SocialMessageHandler messageHandler;
  private final ObjectMapper mapper = new ObjectMapper();

  /** {@inheritDoc} */
  @Override
  public AgentDescriptor descriptor() {
    return DESCRIPTOR;
  }

  /** {@inheritDoc} */
  @Override
  public AgentRunResult run(TaskRunContext context) throws Exception {
    TaskQueue.SocialPayload payload =
        mapper.readValue(context.payload(), TaskQueue.SocialPayload.class);

    IncomingMessage message =
        IncomingMessage.builder()
            // channel 从任务 payload 透传到草稿审批，保证最终回复走原平台。
            .channel(payload.channel())
            .fromId(payload.fromId())
            .fromName(payload.fromName())
            .content(payload.content())
            .type(MessageType.TEXT)
            .isGroup(payload.group())
            .groupId(payload.groupId())
            .timestamp(payload.timestamp())
            .externalEventId(payload.externalEventId())
            .externalMessageId(payload.externalMessageId())
            .receivedAt(LocalDateTime.now())
            .build();

    SocialMessageHandler.HandleResult result = messageHandler.handleClaimed(message, context);
    log.info(
        "[Agent:{}] 社交回复任务处理完成 | id:{} status:{}", agentName(), context.taskId(), result.status());
    return new AgentRunResult(
        result.status(), result.currentStep(), result.reason(), result.draftId());
  }
}
