package com.personaos.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.ai.AiProviderController;
import com.personaos.config.AdminProperties;
import com.personaos.config.PersonaProperties;
import com.personaos.persona.controller.PersonaMaskController;
import com.personaos.research.DailyReviewService;
import com.personaos.research.ResearchController;
import com.personaos.runtime.*;
import com.personaos.runtime.controller.TaskQueryController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证实际 MVC 路由、请求头及门禁前置顺序，而不只直接调用 Controller。 */
class SensitiveQueryFilterTest {
    private final AdminProperties properties = new AdminProperties();
    private final TaskQueryService tasks = mock(TaskQueryService.class);
    private final DailyReviewService research = mock(DailyReviewService.class);
    private final SensitiveQueryFilter filter = new SensitiveQueryFilter(new AdminHttpGuard(properties), new ObjectMapper());
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        properties.setToken("secret");
        when(tasks.getTask("t")).thenReturn(TaskState.builder().taskId("t").status(TaskStatus.READY).build());
        mvc = MockMvcBuilders.standaloneSetup(new TaskQueryController(tasks),
                new PersonaMaskController(new PersonaProperties()), new AiProviderController(List.of()),
                new ResearchController(research, mock(TaskQueue.class), new AdminHttpGuard(properties)))
                .addFilters(filter).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/tasks", "/api/tasks/t", "/api/tasks/t/runs", "/api/tasks/t/events",
            "/api/tasks/t/checkpoints", "/api/persona/masks", "/api/ai/providers",
            "/api/research/daily", "/api/research/daily/latest"})
    void everySensitiveReadRequiresConfiguredMatchingAdminToken(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ADMIN_TOKEN_INVALID"));
        mvc.perform(get(path).header(AdminHttpGuard.HEADER, "wrong")).andExpect(status().isForbidden());
        mvc.perform(get(path).header("X-PersonaOS-Approval-Token", "secret")).andExpect(status().isForbidden());
        verifyNoInteractions(tasks, research);
        properties.setToken("");
        mvc.perform(get(path).header(AdminHttpGuard.HEADER, "secret")).andExpect(status().isServiceUnavailable());
        properties.setToken("secret");
        mvc.perform(get(path).header(AdminHttpGuard.HEADER, "secret")).andExpect(status().is2xxSuccessful());
    }

    @Test
    void encodedAndMatrixPathsRemainProtected() throws Exception {
        mvc.perform(get(java.net.URI.create("/%61pi/tasks"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/tasks;ignored=1/t/events")).andExpect(status().isForbidden());
        verifyNoInteractions(tasks);
    }

    @Test
    void publicHealthAndIndependentBoundariesAreUnaffected() {
        for (String path : List.of("/api/wechat/health", "/api/wechat/message", "/api/mcp/tools", "/actuator/health")) {
            assertTrue(filter.shouldNotFilter(new MockHttpServletRequest("GET", path)));
        }
    }
}
