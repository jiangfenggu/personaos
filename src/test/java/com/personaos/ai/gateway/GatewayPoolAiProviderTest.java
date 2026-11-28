package com.personaos.ai.gateway;

import com.personaos.ai.AiRequest;
import com.personaos.config.PersonaProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证动态中转池 Provider 的池内 fallback 行为。
 */
class GatewayPoolAiProviderTest {

    private final PersonaProperties properties = new PersonaProperties();
    private final AiGatewayEndpointStore endpointStore = mock(AiGatewayEndpointStore.class);
    private final GatewayPoolRegistry registry = mock(GatewayPoolRegistry.class);
    private final OpenAiCompatibleGatewayClient gatewayClient = mock(OpenAiCompatibleGatewayClient.class);
    private final GatewayPoolAiProvider provider =
            new GatewayPoolAiProvider(properties, endpointStore, registry, gatewayClient);

    @Test
    void chatFallsBackToNextLeaseWhenFirstEndpointFails() {
        AiGatewayEndpoint first = endpoint(1L, "https://bad.example", "model-a");
        AiGatewayEndpoint second = endpoint(2L, "https://ok.example", "model-b");
        AiRequest request = AiRequest.cloudChat("system", "hello");
        when(registry.leasesForRequest()).thenReturn(List.of(
                new GatewayEndpointLease(first, "key-a"),
                new GatewayEndpointLease(second, "key-b")
        ));
        when(gatewayClient.chat("https://bad.example", "key-a", "model-a", request, 30000))
                .thenThrow(new RuntimeException("down"));
        when(gatewayClient.chat("https://ok.example", "key-b", "model-b", request, 30000))
                .thenReturn("ok");

        String reply = provider.chat(request);

        assertEquals("ok", reply);
        verify(endpointStore).recordFailure(first);
        verify(endpointStore).recordSuccess(second);
    }

    private AiGatewayEndpoint endpoint(Long id, String baseUrl, String model) {
        return AiGatewayEndpoint.builder()
                .id(id)
                .baseUrl(baseUrl)
                .model(model)
                .timeoutMs(30000)
                .build();
    }
}
