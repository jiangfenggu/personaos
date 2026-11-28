package com.personaos.ai.gateway;

import com.personaos.config.AdminProperties;
import com.personaos.security.AdminHttpGuard;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证 AI 中转池后台接口的鉴权和脱敏行为。
 */
class AiGatewayAdminControllerTest {

    private final AiGatewayIngestionService ingestionService = mock(AiGatewayIngestionService.class);
    private final AiGatewayCandidateStore candidateStore = mock(AiGatewayCandidateStore.class);
    private final AiGatewayEndpointStore endpointStore = mock(AiGatewayEndpointStore.class);
    private final GatewayCandidateValidator validator = mock(GatewayCandidateValidator.class);
    private final AdminProperties adminProperties = new AdminProperties();
    private final AiGatewayAdminController controller;

    AiGatewayAdminControllerTest() {
        adminProperties.setToken("admin");
        controller = new AiGatewayAdminController(
                ingestionService,
                candidateStore,
                endpointStore,
                validator,
                new AdminHttpGuard(adminProperties)
        );
    }

    @Test
    void createCandidateRejectsInvalidAdminToken() {
        ResponseEntity<?> response = controller.createCandidate("wrong", request());

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(ingestionService, never()).ingest(any());
    }

    @Test
    void createCandidateReturnsViewWithoutPlainApiKey() {
        when(ingestionService.ingest(any())).thenReturn(AiGatewayCandidate.builder()
                .id(7L)
                .sourceType(AiGatewayConstants.SOURCE_MANUAL)
                .name("relay")
                .baseUrl("https://relay.example/v1")
                .keyFingerprint("fingerprint")
                .providerType(AiGatewayConstants.PROVIDER_OPENAI_COMPATIBLE)
                .model("gpt-test")
                .status(AiGatewayConstants.CANDIDATE_NEW)
                .build());

        ResponseEntity<?> response = controller.createCandidate("admin", request());

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        String body = String.valueOf(response.getBody());
        assertFalse(body.contains("sk-secret"));
    }

    private AiGatewayAdminController.ManualCandidateRequest request() {
        return new AiGatewayAdminController.ManualCandidateRequest(
                "relay",
                "https://relay.example/v1",
                "sk-secret",
                AiGatewayConstants.PROVIDER_OPENAI_COMPATIBLE,
                "gpt-test",
                null,
                null
        );
    }
}
