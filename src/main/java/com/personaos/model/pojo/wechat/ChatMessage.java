package com.personaos.model.pojo.wechat;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.personaos.infra.JsonMapTypeHandler;
import com.personaos.model.enums.MessageType;
import com.personaos.model.enums.SenderType;
import java.time.LocalDateTime;
import java.util.Map;
import lombok.*;

/**
 * 聊天消息实体类
 *
 * <p>该类用于存储微信消息与系统AI回复，支持多轮会话、上下文、环境信息。 数据库表名: chat_message
 *
 * @author PersonaOS contributors
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "chat_message", autoResultMap = true)
public class ChatMessage {
  /** 任务重跑时复用同一原始消息，防止事实来源重复计数。 */
  private String operationKey;

  private String ownerId;
  private String channel;
  private String subjectType;
  private String subjectId;

  /** 主键ID，自增 */
  @TableId(type = IdType.AUTO)
  private Long id;

  /** 会话ID，用于区分不同用户或群的对话 单聊: 用户ID 群聊: 群ID */
  private String conversationId;

  /** 消息发送者ID */
  private String fromId;

  /** 消息发送者类型：用户/AI */
  private SenderType senderType;

  /** 消息内容 */
  private String content;

  /** 消息类型：文本 / 图片 / 语音 */
  private MessageType messageType;

  /** 消息原始时间戳（毫秒） */
  private Long timestamp;

  /** 系统接收消息时间 */
  private LocalDateTime receivedAt;

  /** 消息上下文 存储关键实体、关键词或对话相关信息（JSON格式） 例: { "天气":"下雨", "假期":"国庆" } */
  @TableField(typeHandler = JsonMapTypeHandler.class)
  private Map<String, Object> context;

  /** 当前环境信息 例: { "date":"2026-03-23", "location":"上海" } */
  @TableField(typeHandler = JsonMapTypeHandler.class)
  private Map<String, Object> env;

  /** 会话步数，用于多轮消息顺序 */
  private Integer conversationStep;

  /**
   * 判断该聊天消息是否来自用户（非机器人/系统）。
   *
   * @return 用户消息返回 {@code true}
   */
  public boolean isFromUser() {
    return SenderType.USER.equals(this.senderType);
  }
}
