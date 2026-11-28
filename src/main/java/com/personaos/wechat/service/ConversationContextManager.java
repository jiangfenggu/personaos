package com.personaos.wechat.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

/** Redis 上下文管理，用于多轮对话 使用 JSON 字符串存储，避免乱码和序列化问题 */
@Component
@RequiredArgsConstructor
public class ConversationContextManager {

  private final RedisTemplate<String, String> redisTemplate;
  private static final ObjectMapper objectMapper = new ObjectMapper();
  private static final long DEFAULT_EXPIRE_SECONDS = 86400; // 1 天

  /** 获取会话上下文 */
  public Map<String, Object> getContext(String conversationId) {
    String json;
    try {
      json = redisTemplate.opsForValue().get(getKey(conversationId));
    } catch (org.springframework.dao.DataAccessException unavailable) {
      return new java.util.HashMap<>();
    }
    if (json == null || json.isEmpty()) {
      return new HashMap<>();
    }
    try {
      return objectMapper.readValue(json, Map.class);
    } catch (IOException e) {
      return new HashMap<>();
    }
  }

  /** 更新整个上下文并存 Redis */
  public void updateContext(String conversationId, Map<String, Object> context) {
    try {
      String json = objectMapper.writeValueAsString(context);
      redisTemplate
          .opsForValue()
          .set(getKey(conversationId), json, DEFAULT_EXPIRE_SECONDS, TimeUnit.SECONDS);
    } catch (JsonProcessingException e) {
      throw new RuntimeException("Map 转 JSON 失败", e);
    } catch (org.springframework.dao.DataAccessException unavailable) {
      // PostgreSQL 已保存聊天事实；缓存更新失败不应让已提交消息成为业务失败或重复来源。
    }
  }

  /** 更新单个字段 */
  public void updateField(String conversationId, String field, Object value) {
    Map<String, Object> context = getContext(conversationId);
    context.put(field, value);
    updateContext(conversationId, context);
  }

  /** 更新最新消息 */
  public void updateLastMessage(String conversationId, String latestMessage) {
    updateField(conversationId, "lastMessage", latestMessage);
  }

  private String getKey(String conversationId) {
    return "conversation:" + conversationId;
  }
}
