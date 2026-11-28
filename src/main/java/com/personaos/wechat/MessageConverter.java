package com.personaos.wechat;

import com.personaos.model.IncomingMessage;
import com.personaos.model.enums.MessageType;
import com.personaos.model.dto.WechatMessageDTO;


import java.time.LocalDateTime;

/**
 * 消息转换器。
 *
 * <p>它把外部微信网关 DTO 转换为系统内部统一消息模型。
 * 安全切面和 Controller 可以基于统一的 {@link IncomingMessage} 继续处理，
 * 避免业务层依赖外部网关字段命名。</p>
 */
public class MessageConverter {

    /**
     * 把微信网关 DTO 转换为内部消息对象。
     *
     * @param dto 微信网关 DTO
     * @return 系统内部统一消息对象
     */
    public static IncomingMessage convert(WechatMessageDTO dto) {
        if (dto == null) {
            return null;
        }

        return IncomingMessage.builder()
                .fromId(dto.getFromUser())            // 微信 ID
                .fromName(dto.getNickname())          // 昵称
                .content(dto.getContent())            // 消息内容
                .type(parseType(dto.getMsgType()))    // 转枚举类型
                .isGroup(Boolean.TRUE.equals(dto.getIsGroup())) // 转 primitive
                .groupId(dto.getGroupId())            // 群 ID
                .timestamp(dto.getTimestamp())        // 原始时间戳
                .receivedAt(LocalDateTime.now())      // 系统接收时间
                .build();
    }

    /**
     * 把网关传入的字符串消息类型转换为内部枚举。
     *
     * @param type 网关消息类型
     * @return 内部消息类型枚举
     */
    private static MessageType parseType(String type) {
        if (type == null) return MessageType.TEXT;

        return switch (type.toLowerCase()) {
            case "image" -> MessageType.IMAGE;
            case "voice" -> MessageType.VOICE;
            default -> MessageType.TEXT;
        };
    }
}
