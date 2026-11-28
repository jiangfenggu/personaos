package com.personaos.model;

import com.personaos.model.enums.MessageType;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 系统内部统一入站消息模型。
 *
 * <p>微信、Telegram、飞书等入口最终都应该转换成这个模型，再进入安全、 认知、Agent 和任务运行时链路。新增的 {@code channel} 字段用于记录消息
 * 来自哪个平台，并决定后续草稿审批通过后应从哪个平台发回去。
 *
 * @since 0.0.1
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IncomingMessage {
  /** 平台稳定事件/消息 ID，用于接收去重；缺失时不按正文永久去重。 */
  private String externalEventId;

  private String externalMessageId;

  /**
   * 消息来源通道。
   *
   * <p>默认值为 {@code WECHAT}，用于兼容当前已有微信入口。
   */
  @Builder.Default private String channel = "WECHAT";

  /** 外部平台发送人 ID。 */
  private String fromId;

  /** 外部平台发送人展示名。 */
  private String fromName;

  /** 消息正文。 */
  private String content;

  /** 消息类型。 */
  private MessageType type;

  /** 是否为群消息。 */
  private boolean isGroup;

  /** 群 ID，非群消息时为空。 */
  private String groupId;

  /** 外部平台原始消息时间戳。 */
  private Long timestamp;

  /** PersonaOS 接收到消息的时间。 */
  private LocalDateTime receivedAt;
}
