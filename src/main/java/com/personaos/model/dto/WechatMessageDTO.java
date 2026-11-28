package com.personaos.model.dto;

import lombok.Data;

/**
 * 微信网关原始消息 DTO
 * 仅用于接收 Python 网关 HTTP POST 数据
 * 与内部模型分离，方便以后扩展多渠道
 * @author PersonaOS contributors
 */
@Data
public class WechatMessageDTO {

    /** 发消息人的微信 ID */
    private String fromUser;

    /** 发消息人的昵称 */
    private String nickname;

    /** 消息内容 */
    private String content;

    /** 消息类型：text/image/voice */
    private String msgType;

    /** 是否是群消息 */
    private Boolean isGroup;

    /** 群 ID（群消息时有值） */
    private String groupId;

    /** 消息发送时间戳（毫秒） */
    private Long timestamp;
}
