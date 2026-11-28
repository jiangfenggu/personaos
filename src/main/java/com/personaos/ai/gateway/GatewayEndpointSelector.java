package com.personaos.ai.gateway;

import com.personaos.config.PersonaProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * AI 中转 endpoint 选择器。
 *
 * <p>选择器只依赖生产池快照：先过滤禁用和熔断中的 endpoint，再按优先级分组，
 * 组内按权重随机，生成单次请求的尝试顺序。</p>
 */
@Service
@RequiredArgsConstructor
public class GatewayEndpointSelector {

    private final AiGatewayEndpointStore endpointStore;
    private final PersonaProperties properties;

    /**
     * 为一次请求选择可尝试的 endpoint。
     *
     * @return endpoint 尝试顺序
     */
    public List<AiGatewayEndpoint> selectForRequest() {
        int maxAttempts = maxAttempts();
        LocalDateTime now = LocalDateTime.now();
        List<AiGatewayEndpoint> available = endpointStore.listEnabled().stream()
                .filter(endpoint -> !isCircuitOpen(endpoint, now))
                .sorted(Comparator.comparing(endpoint -> nullToDefault(endpoint.getPriority(), 100)))
                .toList();
        if (available.isEmpty()) {
            return List.of();
        }

        List<AiGatewayEndpoint> selected = new ArrayList<>();
        List<AiGatewayEndpoint> remaining = new ArrayList<>(available);
        while (!remaining.isEmpty() && selected.size() < maxAttempts) {
            int bestPriority = nullToDefault(remaining.get(0).getPriority(), 100);
            List<AiGatewayEndpoint> priorityGroup = remaining.stream()
                    .filter(endpoint -> nullToDefault(endpoint.getPriority(), 100) == bestPriority)
                    .collect(Collectors.toCollection(ArrayList::new));
            AiGatewayEndpoint chosen = weightedPick(priorityGroup);
            selected.add(chosen);
            remaining.removeIf(endpoint -> endpoint.getId().equals(chosen.getId()));
        }
        return selected;
    }
    /**
     * 判断条件（CircuitOpen）。
     *
     * @param endpoint 参数
     * @param now 参数
     * @return 返回值
     */

    private boolean isCircuitOpen(AiGatewayEndpoint endpoint, LocalDateTime now) {
        return AiGatewayConstants.CIRCUIT_OPEN.equals(endpoint.getCircuitStatus())
                && endpoint.getCircuitOpenUntil() != null
                && endpoint.getCircuitOpenUntil().isAfter(now);
    }
    /**
     * 执行内部方法 weightedPick。
     *
     * @param endpoints 参数
     * @return 返回值
     */

    private AiGatewayEndpoint weightedPick(List<AiGatewayEndpoint> endpoints) {
        int totalWeight = endpoints.stream()
                .mapToInt(endpoint -> Math.max(1, nullToDefault(endpoint.getWeight(), 1)))
                .sum();
        int ticket = ThreadLocalRandom.current().nextInt(totalWeight);
        int cursor = 0;
        for (AiGatewayEndpoint endpoint : endpoints) {
            cursor += Math.max(1, nullToDefault(endpoint.getWeight(), 1));
            if (ticket < cursor) {
                return endpoint;
            }
        }
        return endpoints.get(0);
    }
    /**
     * 执行内部方法 maxAttempts。
     *
     * @return 返回值
     */

    private int maxAttempts() {
        Integer value = properties.getAi().getGatewayPool().getMaxAttempts();
        return value == null || value <= 0 ? 3 : value;
    }
    /**
     * 执行内部方法 nullToDefault。
     *
     * @param value 参数
     * @param fallback 参数
     * @return 返回值
     */

    private int nullToDefault(Integer value, int fallback) {
        return value == null ? fallback : value;
    }
}
