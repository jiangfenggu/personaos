package com.personaos.wechat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.personaos.model.IncomingMessage;
import com.personaos.model.enums.MessageType;
import com.personaos.model.enums.SenderType;
import com.personaos.model.pojo.wechat.ChatMessage;
import com.personaos.persona.EnvironmentProvider;
import com.personaos.wechat.mapper.ChatMessageMapper;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 聊天消息服务。
 *
 * <p>负责： 1. 保存用户消息和 AI 消息到数据库 2. 更新 Redis 上下文（JSON格式） 3. 支持多轮会话、会话步数
 *
 * @author PersonaOS contributors
 */
@Service
@RequiredArgsConstructor
public class ChatMessageService {

  private final ChatMessageMapper chatMessageMapper;
  private final ConversationContextManager contextManager;
  private final EnvironmentProvider environmentProvider;
  private final com.personaos.social.SocialWriteStore writeStore;
  private final com.personaos.owner.OwnerIdentityService ownerIdentity;
  private final com.personaos.memory.longterm.service.MemorySubjectResolver subjects;

  /**
   * 保存用户消息并更新 Redis 会话上下文。
   *
   * @param msg 用户输入消息
   */
  public ChatMessage saveUserMessage(IncomingMessage msg) {
    return saveUserMessage(msg, null);
  }

  /** 网络环境采集在事务外；真正落库由带租约校验的 Store 完成。 */
  public ChatMessage saveUserMessage(
      IncomingMessage msg, com.personaos.agent.TaskRunContext runContext) {
    String conversationId = com.personaos.channel.ConversationKey.of(ownerIdentity.ownerKey(), msg);
    var subject = subjects.resolve(msg);

    // 获取当前会话步数
    Integer step = countStep(conversationId);

    // 获取当前上下文
    Map<String, Object> context = contextManager.getContext(conversationId);

    // 构建消息实体
    ChatMessage entity =
        ChatMessage.builder()
            .ownerId(ownerIdentity.ownerKey())
            .channel(msg.getChannel())
            .subjectType(subject == null ? null : subject.subjectType())
            .subjectId(subject == null ? null : subject.subjectId())
            .conversationId(conversationId)
            .fromId(msg.getFromId())
            .senderType(SenderType.USER)
            .content(msg.getContent())
            .messageType(msg.getType())
            .timestamp(System.currentTimeMillis())
            .receivedAt(msg.getReceivedAt())
            .context(context)
            .env(environmentProvider.getCurrentEnv())
            .conversationStep(step)
            .build();

    // 保存到数据库
    if (runContext != null) entity = writeStore.saveMessage(runContext, entity);
    else chatMessageMapper.insert(entity);

    // 更新 Redis 上下文的最新消息
    contextManager.updateLastMessage(conversationId, msg.getContent());
    return entity;
  }

  /**
   * 保存 AI 消息并更新 Redis 会话上下文。
   *
   * @param conversationId 会话 ID
   * @param content AI 消息内容
   * @param type 消息类型
   */
  public void saveAiMessage(String conversationId, String content, MessageType type) {
    ChatMessage entity =
        ChatMessage.builder()
            .conversationId(conversationId)
            .fromId("AI")
            .senderType(SenderType.AI)
            .content(content)
            .messageType(type)
            .timestamp(System.currentTimeMillis())
            .receivedAt(LocalDateTime.now())
            .context(contextManager.getContext(conversationId))
            // 调用外部 Provider
            .env(environmentProvider.getCurrentEnv())
            .conversationStep(countStep(conversationId))
            .build();

    chatMessageMapper.insert(entity);
    contextManager.updateLastMessage(conversationId, content);
  }

  /**
   * 获取最近的对话历史。
   *
   * <p>数据库查询按 ID 倒序取最近 limit 条，返回前再反转为时间正序， 确保交给 AI 的上下文是从旧到新的自然对话顺序。
   *
   * @param conversationId 会话 ID
   * @param limit 最大返回条数
   * @return 最近消息列表，按时间正序排列
   */
  public List<ChatMessage> findRecentMessages(String conversationId, int limit) {
    // 使用 MyBatis-Plus 分页插件取最近的 N 条
    Page<ChatMessage> page = new Page<>(1, limit);
    LambdaQueryWrapper<ChatMessage> wrapper =
        new LambdaQueryWrapper<ChatMessage>()
            .eq(ChatMessage::getConversationId, conversationId)
            .orderByDesc(ChatMessage::getId); // 先按最新消息排序

    IPage<ChatMessage> result = chatMessageMapper.selectPage(page, wrapper);
    List<ChatMessage> list = result.getRecords();

    // 因为 AI 需要从旧到新的顺序阅读，所以我们要把查出来的列表反转
    Collections.reverse(list);
    return list;
  }

  /**
   * 计算下一条消息的会话步数。
   *
   * @param conversationId 会话 ID
   * @return 下一条消息应使用的步数
   */
  private Integer countStep(String conversationId) {
    return Math.toIntExact(
        chatMessageMapper.selectCount(
                new LambdaQueryWrapper<ChatMessage>()
                    .eq(ChatMessage::getConversationId, conversationId))
            + 1);
  }
}
