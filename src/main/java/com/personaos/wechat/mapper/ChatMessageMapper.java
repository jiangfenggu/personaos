package com.personaos.wechat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.personaos.model.pojo.wechat.ChatMessage;
import org.apache.ibatis.annotations.Mapper;

/**
 * 聊天消息 Mapper
 * 使用 MyBatis-Plus 提供 CRUD
 * @author PersonaOS contributors
 */
@Mapper
public interface ChatMessageMapper extends BaseMapper<ChatMessage> {
}
