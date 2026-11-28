package com.personaos.research;
import com.personaos.config.AdminProperties;
import com.personaos.runtime.TaskQueue;
import com.personaos.security.AdminHttpGuard;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Pipeline task creation has the same fail-closed admin boundary as execution tasks. */
class ResearchControllerTest {
    @Test void anonymousPipelineCannotCreateTasks() {
        var queue = mock(TaskQueue.class);
        var config = new AdminProperties();
        var controller = new ResearchController(mock(DailyReviewService.class), queue, new AdminHttpGuard(config));
        assertEquals(503, controller.triggerPipeline(null).getStatusCode().value());
        config.setToken("secret");
        assertEquals(403, controller.triggerPipeline("wrong").getStatusCode().value());
        verifyNoInteractions(queue);
        when(queue.submitSystemTask("RESEARCH_PIPELINE", "{}", 5)).thenReturn("task");
        assertEquals(200, controller.triggerPipeline("secret").getStatusCode().value());
    }
}
