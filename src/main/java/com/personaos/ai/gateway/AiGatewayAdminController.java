package com.personaos.ai.gateway;

import com.personaos.security.AdminHttpGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * AI 中转池后台管理接口。
 *
 * <p>接口只面向后台管理面，统一使用 {@link AdminHttpGuard} 保护。返回视图只包含 key 指纹，
 * 不返回任何明文 API Key。</p>
 */
@RestController
@RequestMapping("/api/admin/ai-gateways")
@RequiredArgsConstructor
public class AiGatewayAdminController {

    private final AiGatewayIngestionService ingestionService;
    private final AiGatewayCandidateStore candidateStore;
    private final AiGatewayEndpointStore endpointStore;
    private final GatewayCandidateValidator validator;
    private final AdminHttpGuard adminHttpGuard;

    /**
     * 手动导入一个中转候选。
     *
     * @param token 后台管理令牌
     * @param request 手动导入请求
     * @return 候选视图
     */
    @PostMapping("/candidates")
    public ResponseEntity<?> createCandidate(
            @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
            @RequestBody ManualCandidateRequest request) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        AiGatewayCandidate candidate = ingestionService.ingest(new AiGatewayIngestionRequest(
                AiGatewayConstants.SOURCE_MANUAL,
                request.sourceId(),
                request.sourceUrl(),
                request.name(),
                request.baseUrl(),
                request.apiKey(),
                request.providerType(),
                request.model()
        ));
        return ResponseEntity.status(HttpStatus.CREATED).body(CandidateView.from(candidate));
    }

    /**
     * 查询候选池。
     *
     * @param token 后台管理令牌
     * @param limit 返回数量
     * @return 候选列表
     */
    @GetMapping("/candidates")
    public ResponseEntity<?> listCandidates(
            @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
            @RequestParam(defaultValue = "50") int limit) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        return ResponseEntity.ok(candidateStore.listRecent(limit).stream().map(CandidateView::from).toList());
    }

    /**
     * 验证候选中转。
     *
     * @param token 后台管理令牌
     * @param id 候选 ID
     * @return 验证结果
     */
    @PostMapping("/candidates/{id}/validate")
    public ResponseEntity<?> validateCandidate(
            @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
            @PathVariable Long id) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        AiGatewayCandidate candidate = candidateStore.find(id);
        if (candidate == null) {
            return notFound("AI_GATEWAY_CANDIDATE_NOT_FOUND", "中转候选不存在");
        }
        candidateStore.markValidating(candidate);
        GatewayValidationResult result = validator.validate(candidate);
        candidateStore.markValidationResult(candidate, result);
        return ResponseEntity.ok(Map.of(
                "success", result.success(),
                "latencyMs", result.latencyMs(),
                "error", result.error() == null ? "" : result.error()
        ));
    }

    /**
     * 晋升验证通过的候选到生产池。
     *
     * @param token 后台管理令牌
     * @param id 候选 ID
     * @return endpoint 视图
     */
    @PostMapping("/candidates/{id}/promote")
    public ResponseEntity<?> promoteCandidate(
            @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
            @PathVariable Long id) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        AiGatewayCandidate candidate = candidateStore.find(id);
        if (candidate == null) {
            return notFound("AI_GATEWAY_CANDIDATE_NOT_FOUND", "中转候选不存在");
        }
        if (!AiGatewayConstants.CANDIDATE_VALID.equals(candidate.getStatus())
                && !AiGatewayConstants.CANDIDATE_PROMOTED.equals(candidate.getStatus())) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "AI_GATEWAY_CANDIDATE_NOT_VALID",
                    "message", "候选必须先验证通过才能晋升"
            ));
        }
        AiGatewayEndpoint endpoint = endpointStore.promote(candidate);
        candidateStore.markPromoted(candidate);
        return ResponseEntity.ok(EndpointView.from(endpoint));
    }

    /**
     * 查询生产中转池。
     *
     * @param token 后台管理令牌
     * @param limit 返回数量
     * @return endpoint 列表
     */
    @GetMapping
    public ResponseEntity<?> listEndpoints(
            @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
            @RequestParam(defaultValue = "50") int limit) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        List<EndpointView> endpoints = endpointStore.list(limit).stream().map(EndpointView::from).toList();
        return ResponseEntity.ok(endpoints);
    }

    /**
     * 启用或禁用生产 endpoint。
     *
     * @param token 后台管理令牌
     * @param id endpoint ID
     * @param request 状态请求
     * @return endpoint 视图
     */
    @PatchMapping("/{id}")
    public ResponseEntity<?> updateEndpoint(
            @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
            @PathVariable Long id,
            @RequestBody EndpointUpdateRequest request) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        boolean updated = endpointStore.updateSettings(
                id,
                request.enabled(),
                request.weight(),
                request.priority(),
                request.timeoutMs()
        );
        if (!updated) {
            return notFound("AI_GATEWAY_ENDPOINT_NOT_FOUND", "中转 endpoint 不存在");
        }
        return ResponseEntity.ok(EndpointView.from(endpointStore.find(id)));
    }

    /**
     * 删除生产 endpoint。
     *
     * @param token 后台管理令牌
     * @param id endpoint ID
     * @return 删除结果
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteEndpoint(
            @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
            @PathVariable Long id) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        boolean deleted = endpointStore.delete(id);
        if (!deleted) {
            return notFound("AI_GATEWAY_ENDPOINT_NOT_FOUND", "中转 endpoint 不存在");
        }
        return ResponseEntity.ok(Map.of("deleted", true));
    }
    /**
     * 执行内部方法 notFound。
     *
     * @param code 参数
     * @param message 参数
     * @return 返回值
     */

    private ResponseEntity<Map<String, Object>> notFound(String code, String message) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("code", code, "message", message));
    }

    /**
     * 手动候选录入请求。
     *
     * @param name 展示名称
     * @param baseUrl 中转基础地址
     * @param apiKey 明文 API Key，仅用于入库前加密
     * @param providerType 协议类型
     * @param model 模型名称
     * @param sourceId 来源 ID
     * @param sourceUrl 来源地址
     */
    public record ManualCandidateRequest(
            String name,
            String baseUrl,
            String apiKey,
            String providerType,
            String model,
            String sourceId,
            String sourceUrl
    ) {
    }

    /**
     * endpoint 状态与运行策略更新请求。
     *
     * @param enabled 是否启用；为空时不更新
     * @param weight 权重；为空时不更新
     * @param priority 优先级；为空时不更新
     * @param timeoutMs 超时时间；为空时不更新
     */
    public record EndpointUpdateRequest(Boolean enabled, Integer weight, Integer priority, Integer timeoutMs) {
    }

    /**
     * 候选池后台视图。
     */
    public record CandidateView(
            Long id,
            String sourceType,
            String sourceId,
            String sourceUrl,
            String name,
            String baseUrl,
            String keyFingerprint,
            String providerType,
            String model,
            String status,
            String validationError,
            Integer latencyMs
    ) {
        /**
         * 转换候选实体为后台视图。
         *
         * @param candidate 候选实体
         * @return 后台视图
         */
        public static CandidateView from(AiGatewayCandidate candidate) {
            return new CandidateView(
                    candidate.getId(),
                    candidate.getSourceType(),
                    candidate.getSourceId(),
                    candidate.getSourceUrl(),
                    candidate.getName(),
                    candidate.getBaseUrl(),
                    candidate.getKeyFingerprint(),
                    candidate.getProviderType(),
                    candidate.getModel(),
                    candidate.getStatus(),
                    candidate.getValidationError(),
                    candidate.getLatencyMs()
            );
        }
    }

    /**
     * 生产 endpoint 后台视图。
     */
    public record EndpointView(
            Long id,
            Long sourceCandidateId,
            String sourceType,
            String name,
            String baseUrl,
            String keyFingerprint,
            String providerType,
            String model,
            Boolean enabled,
            Integer weight,
            Integer priority,
            Integer timeoutMs,
            Integer failureCount,
            Integer successCount,
            String circuitStatus,
            String trustLevel,
            String validationStatus
    ) {
        /**
         * 转换 endpoint 实体为后台视图。
         *
         * @param endpoint endpoint 实体
         * @return 后台视图
         */
        public static EndpointView from(AiGatewayEndpoint endpoint) {
            return new EndpointView(
                    endpoint.getId(),
                    endpoint.getSourceCandidateId(),
                    endpoint.getSourceType(),
                    endpoint.getName(),
                    endpoint.getBaseUrl(),
                    endpoint.getKeyFingerprint(),
                    endpoint.getProviderType(),
                    endpoint.getModel(),
                    endpoint.getEnabled(),
                    endpoint.getWeight(),
                    endpoint.getPriority(),
                    endpoint.getTimeoutMs(),
                    endpoint.getFailureCount(),
                    endpoint.getSuccessCount(),
                    endpoint.getCircuitStatus(),
                    endpoint.getTrustLevel(),
                    endpoint.getValidationStatus()
            );
        }
    }
}
