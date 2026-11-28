package com.personaos.runtime;

import com.personaos.config.AdminProperties;
import com.personaos.content.ContentController;
import com.personaos.content.ContentPipelineService;
import com.personaos.execution.ExecutionController;
import com.personaos.research.DailyReviewService;
import com.personaos.research.ResearchController;
import com.personaos.security.AdminHttpGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Exercise actual mapped HTTP methods, including header propagation and stable errors. */
class TaskSubmissionHttpTest {
    private final TaskQueue queue = mock(TaskQueue.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        var properties = new AdminProperties(); properties.setToken("secret");
        var guard = new AdminHttpGuard(properties);
        mvc = MockMvcBuilders.standaloneSetup(new ExecutionController(queue, guard),
                new ContentController(mock(ContentPipelineService.class), queue, guard),
                new ResearchController(mock(DailyReviewService.class), queue, guard))
                .setControllerAdvice(new TaskSubmissionAdvice()).build();
        when(queue.toJson(any())).thenReturn("{}");
        when(queue.submitSystemTask(anyString(), anyString(), anyInt(), anyString(), eq("request-1"))).thenReturn("original");
    }

    @Test
    void executionHeaderUsesTrustedScopeAndReturnsAcceptance() throws Exception {
        mvc.perform(post("/api/execution/tool-call").header(AdminHttpGuard.HEADER, "secret")
                .header("Idempotency-Key", "request-1").contentType("application/json")
                .content("{\"toolName\":\"read_task_status\",\"arguments\":{}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.taskId").value("original"))
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
        verify(queue).submitSystemTask(eq(TaskTypes.EXECUTION_TOOL_CALL), anyString(), anyInt(), eq("console:execution"), eq("request-1"));
    }

    @Test
    void otherEntrypointsPreserveKeyAndSeparateOperationScope() throws Exception {
        String[] paths = {"/api/content/produce", "/api/content/publish", "/api/research/pipeline"};
        String[] bodies = {"{\"topic\":\"topic\"}", "{\"contentPieceId\":1}", ""};
        String[] scopes = {"console:produce", "console:publish", "console:research"};
        for (int i = 0; i < paths.length; i++) {
            mvc.perform(post(paths[i]).header(AdminHttpGuard.HEADER, "secret").header("Idempotency-Key", "request-1")
                    .contentType("application/json").content(bodies[i]))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.taskId").value("original"));
            verify(queue).submitSystemTask(anyString(), anyString(), anyInt(), eq(scopes[i]), eq("request-1"));
        }
    }

    @Test
    void keyNeverReplacesAuthenticationAndConflictHasStableCode() throws Exception {
        mvc.perform(post("/api/research/pipeline").header("Idempotency-Key", "request-1"))
                .andExpect(status().isForbidden());
        verify(queue, never()).submitSystemTask(anyString(), anyString(), anyInt(), anyString(), anyString());
        when(queue.submitSystemTask(anyString(), anyString(), anyInt(), anyString(), eq("conflict")))
                .thenThrow(new TaskSubmissionException("同一请求键不能用于不同任务参数", true));
        mvc.perform(post("/api/research/pipeline").header(AdminHttpGuard.HEADER, "secret").header("Idempotency-Key", "conflict"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TASK_SUBMISSION_CONFLICT"));
        when(queue.submitSystemTask(anyString(), anyString(), anyInt(), anyString(), eq("bad key")))
                .thenThrow(new TaskSubmissionException("invalid", false));
        mvc.perform(post("/api/research/pipeline").header(AdminHttpGuard.HEADER, "secret").header("Idempotency-Key", "bad key"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
    }
}
