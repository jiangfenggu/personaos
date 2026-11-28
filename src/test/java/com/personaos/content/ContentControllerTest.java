package com.personaos.content;

import com.personaos.config.AdminProperties;
import com.personaos.runtime.TaskQueue;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.AdminHttpGuard;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证内容 HTTP 入口只负责归一化选题并入队，不直接执行内容生产。
 */
@SuppressWarnings("unchecked")
class ContentControllerTest {

    private final ContentPipelineService contentPipelineService = mock(ContentPipelineService.class);
    private final TaskQueue taskQueue = mock(TaskQueue.class);
    private final AdminProperties adminProperties = new AdminProperties();
    private final ContentController controller =
            new ContentController(contentPipelineService, taskQueue, new AdminHttpGuard(adminProperties));

    ContentControllerTest() {
        adminProperties.setToken("admin");
    }

    @Test
    void produceNullRequestUsesDefaultTopicAndQueuesTask() {
        when(taskQueue.toJson(any())).thenReturn("{\"topic\":\"今日热点\"}");
        when(taskQueue.submitSystemTask(eq(TaskTypes.CONTENT_PRODUCTION), any(), eq(4))).thenReturn("task-1");

        ResponseEntity<?> response = controller.produce("admin", null);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        ArgumentCaptor<Map<String, String>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskQueue).toJson(payloadCaptor.capture());
        assertEquals("今日热点", payloadCaptor.getValue().get("topic"));
        verify(taskQueue).submitSystemTask(TaskTypes.CONTENT_PRODUCTION, "{\"topic\":\"今日热点\"}", 4);
    }

    @Test
    void produceTrimsAndLimitsTopicBeforeQueueing() {
        String longTopic = "  " + "A".repeat(140) + "  ";
        when(taskQueue.toJson(any())).thenReturn("{\"topic\":\"limited\"}");
        when(taskQueue.submitSystemTask(eq(TaskTypes.CONTENT_PRODUCTION), any(), eq(4))).thenReturn("task-2");

        controller.produce("admin", new ContentController.ProduceRequest(longTopic));

        ArgumentCaptor<Map<String, String>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskQueue).toJson(payloadCaptor.capture());
        String topic = payloadCaptor.getValue().get("topic");
        assertEquals(120, topic.length());
        assertEquals("A".repeat(120), topic);
    }

    @Test
    void produceRejectsInvalidAdminToken() {
        ResponseEntity<?> response = controller.produce("wrong", new ContentController.ProduceRequest("AI"));

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(taskQueue, never()).submitSystemTask(any(), any(), any(Integer.class));
        verifyNoInteractions(contentPipelineService);
    }
}
