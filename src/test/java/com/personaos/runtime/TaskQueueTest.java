package com.personaos.runtime;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** PostgreSQL 接收成功与 Redis 信号失败是不同契约，不能把后者报告成提交失败。 */
class TaskQueueTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final TaskSubmissionStore store = mock(TaskSubmissionStore.class);
    private final TaskQueue queue = new TaskQueue(redis, store);
    @SuppressWarnings("unchecked")
    private final ListOperations<String, String> lists = mock(ListOperations.class);

    @Test
    void submitsOnlyAfterDurableAcceptance() {
        when(redis.opsForList()).thenReturn(lists);
        when(store.accept(any(), isNull(), isNull())).thenAnswer(call -> {
            TaskState state = call.getArgument(0);
            assertEquals(TaskStatus.QUEUED, state.getStatus()); assertEquals("hello", state.getContent());
            return new TaskSubmissionStore.Accepted(state.getTaskId(), true);
        });
        assertNotNull(queue.submitSocialReply("friend", "Friend", "hello"));
        var order = inOrder(store, lists);
        order.verify(store).accept(any(), isNull(), isNull());
        order.verify(lists).rightPush(eq(TaskQueue.NORMAL_QUEUE), anyString());
    }

    @Test
    void redisFailureStillReturnsAcceptedTaskId() {
        when(store.accept(any(), any(), any())).thenReturn(new TaskSubmissionStore.Accepted("accepted", true));
        when(redis.opsForList()).thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("down"));
        assertEquals("accepted", queue.submitSystemTask("TYPE", "{}", 3));
    }

    @Test
    void databaseFailureDoesNotSendSignalOrReturnSuccess() {
        when(store.accept(any(), any(), any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("down"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> queue.submitImmediate("TYPE", "{}"));
        verifyNoInteractions(redis);
    }

    @Test
    void repeatedKeyReturnsOriginalTaskWithoutSendingNewPayload() {
        when(store.accept(any(), eq("console:execution"), eq("key"))).thenReturn(new TaskSubmissionStore.Accepted("original", false));
        assertEquals("original", queue.submitSystemTask("TYPE", "{}", 3, "console:execution", "key"));
        verifyNoInteractions(redis);
    }
}
