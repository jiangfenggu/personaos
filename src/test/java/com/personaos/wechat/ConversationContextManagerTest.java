package com.personaos.wechat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.personaos.wechat.service.ConversationContextManager;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;

class ConversationContextManagerTest {
  @Test
  void unavailableCacheDoesNotBlockDurableConversationProcessing() {
    @SuppressWarnings("unchecked")
    RedisTemplate<String, String> redis = mock(RedisTemplate.class);
    when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("offline"));
    var context = new ConversationContextManager(redis);
    assertTrue(context.getContext("v2:conversation").isEmpty());
    assertDoesNotThrow(() -> context.updateLastMessage("v2:conversation", "hello"));
  }
}
