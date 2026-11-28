package com.personaos.dream;

import com.personaos.config.AdminProperties;
import com.personaos.security.AdminHttpGuard;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证 Dream HTTP 管理入口受后台令牌保护。
 */
class DreamControllerTest {

    private final DreamInsightService service = mock(DreamInsightService.class);
    private final AdminProperties adminProperties = new AdminProperties();
    private final DreamController controller = new DreamController(service, new AdminHttpGuard(adminProperties));

    DreamControllerTest() {
        adminProperties.setToken("admin");
    }

    @Test
    void listRejectsInvalidAdminToken() {
        ResponseEntity<?> response = controller.list("wrong", null, null, 50);

        assertEquals(403, response.getStatusCode().value());
        verify(service, never()).list(null, null, 50);
    }

    @Test
    void runAllowsMatchingAdminToken() {
        when(service.runDreamForLastHours(24)).thenReturn(List.of());

        ResponseEntity<?> response = controller.run("admin", 24);

        assertEquals(200, response.getStatusCode().value());
        verify(service).runDreamForLastHours(24);
    }

    @Test
    void approveAllowsMatchingAdminToken() {
        DreamInsight insight = DreamInsight.builder().id(7L).build();
        DreamInsightService.ApproveResult result = new DreamInsightService.ApproveResult(
                insight, DreamActionExecutor.ActionResult.noop("测试"));
        when(service.approve(7L)).thenReturn(result);

        ResponseEntity<?> response = controller.approve("admin", 7L);

        assertEquals(200, response.getStatusCode().value());
        verify(service).approve(7L);
    }
}
