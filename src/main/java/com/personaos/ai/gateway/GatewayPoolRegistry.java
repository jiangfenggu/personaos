package com.personaos.ai.gateway;

import com.personaos.security.SecretCryptoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 中转池运行时容器。
 *
 * <p>Registry 从生产池选择 endpoint，并把数据库中的密文 API Key 解密为单次调用可用的
 * {@link GatewayEndpointLease}。这就是运行时保存 URL、密钥和模型参数的容器；配置文件仍不保存中转信息。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GatewayPoolRegistry {

    private final GatewayEndpointSelector endpointSelector;
    private final SecretCryptoService secretCryptoService;
    private final AiGatewayEndpointStore endpointStore;

    /**
     * 为一次请求创建 endpoint 凭据列表。
     *
     * @return 按尝试顺序排列的临时凭据
     */
    public List<GatewayEndpointLease> leasesForRequest() {
        List<GatewayEndpointLease> leases = new ArrayList<>();
        for (AiGatewayEndpoint endpoint : endpointSelector.selectForRequest()) {
            try {
                leases.add(new GatewayEndpointLease(
                        endpoint,
                        secretCryptoService.decrypt(endpoint.getApiKeyCiphertext())
                ));
            } catch (Exception e) {
                endpointStore.recordFailure(endpoint);
                log.warn("[AI gateway registry] decrypt endpoint key failed endpoint={} reason={}",
                        endpoint.getId(), e.getMessage());
            }
        }
        return leases;
    }
}
