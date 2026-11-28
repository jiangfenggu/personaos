package com.personaos.rag;

import com.personaos.config.AdminProperties;
import com.personaos.config.RagProperties;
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
 * 验证 RAG HTTP 管理入口受后台令牌和 RAG 开关共同保护。
 */
class RagControllerTest {

    private final RagService service = mock(RagService.class);
    private final RagProperties ragProperties = new RagProperties();
    private final AdminProperties adminProperties = new AdminProperties();
    private final RagController controller =
            new RagController(service, ragProperties, new AdminHttpGuard(adminProperties));

    RagControllerTest() {
        adminProperties.setToken("admin");
    }

    @Test
    void ingestReturnsUnavailableWhenRagDisabled() {
        ResponseEntity<?> response = controller.ingest("admin", new RagController.IngestRequest("text", "NOTE", "1"));

        assertEquals(503, response.getStatusCode().value());
        verify(service, never()).ingest("text", "NOTE", "1");
    }

    @Test
    void searchRejectsInvalidAdminTokenWhenEnabled() {
        ragProperties.setEnabled(true);

        ResponseEntity<?> response = controller.search("wrong", "hello", 5);

        assertEquals(403, response.getStatusCode().value());
        verify(service, never()).search("hello", 5);
    }

    @Test
    void searchAllowsMatchingAdminTokenWhenEnabled() {
        ragProperties.setEnabled(true);
        when(service.search("hello", 5)).thenReturn(List.of());

        ResponseEntity<?> response = controller.search("admin", "hello", 5);

        assertEquals(200, response.getStatusCode().value());
        verify(service).search("hello", 5);
    }
}
