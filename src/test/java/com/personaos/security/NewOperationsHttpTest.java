package com.personaos.security;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.personaos.approval.risk.*;
import com.personaos.config.AdminProperties;
import com.personaos.infra.ApiProblemAdvice;
import com.personaos.memory.ExecutionLearningService;
import com.personaos.orchestration.*;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.runtime.TaskQueue;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 新增管理入口也验证真实 HTTP 门禁，不只在服务层测试成功路径。 */
class NewOperationsHttpTest {
  @Test
  void goalAndRiskEndpointsRejectMissingOrWrongTokensBeforeBusinessAccess() throws Exception {
    var config = new AdminProperties();
    config.setToken("fixture-admin");
    var guard = new AdminHttpGuard(config);
    var risks = mock(RiskReviewService.class);
    var tasks = mock(TaskQueue.class);
    var mvc =
        MockMvcBuilders.standaloneSetup(
                new RiskReviewController(guard, risks),
                new GoalController(
                    guard,
                    tasks,
                    mock(PlanV2Store.class),
                    mock(ExecutionLearningService.class),
                    mock(OwnerIdentityService.class),
                    mock(JdbcTemplate.class)))
            .setControllerAdvice(new ApiProblemAdvice())
            .build();
    mvc.perform(get("/api/risk-reviews")).andExpect(status().isForbidden());
    mvc.perform(
            post("/api/goals")
                .contentType("application/json")
                .content("{\"goal\":\"report\"}")
                .header(AdminHttpGuard.HEADER, "wrong"))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/risk-reviews/1/decisions")
                .contentType("application/json")
                .content("{\"version\":1,\"decision\":\"APPROVED\"}"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(risks, tasks);
    mvc.perform(
            post("/api/goals")
                .contentType("application/json")
                .content("{\"goal\":\"\"}")
                .header(AdminHttpGuard.HEADER, "fixture-admin"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(tasks);
  }
}
