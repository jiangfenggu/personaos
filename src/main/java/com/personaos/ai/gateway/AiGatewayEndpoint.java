package com.personaos.ai.gateway;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * AI 中转生产 endpoint。
 *
 * <p>只有验证通过并晋升后的 endpoint 才会参与运行时 AI 路由。运行时会持续回填成功、失败和熔断状态，
 * 用于在不稳定中转池里自动避开故障节点。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("ai_gateway_endpoint")
public class AiGatewayEndpoint {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("source_candidate_id")
    private Long sourceCandidateId;

    /** 来源类型：MANUAL/CRAWLER/IMPORT/SYNC。 */
    @TableField("source_type")
    private String sourceType;

    @TableField("name")
    private String name;

    @TableField("base_url")
    private String baseUrl;

    @TableField("base_url_fingerprint")
    private String baseUrlFingerprint;

    @TableField("api_key_ciphertext")
    private String apiKeyCiphertext;

    @TableField("key_fingerprint")
    private String keyFingerprint;

    /** 协议类型，第一版支持 OPENAI_COMPATIBLE。 */
    @TableField("provider_type")
    private String providerType;

    @TableField("model")
    private String model;

    @TableField("enabled")
    private Boolean enabled;

    @TableField("weight")
    private Integer weight;

    @TableField("priority")
    private Integer priority;

    @TableField("timeout_ms")
    private Integer timeoutMs;

    @TableField("failure_count")
    private Integer failureCount;

    @TableField("success_count")
    private Integer successCount;

    @TableField("last_success_at")
    private LocalDateTime lastSuccessAt;

    @TableField("last_failure_at")
    private LocalDateTime lastFailureAt;

    /** 熔断状态：CLOSED/OPEN/HALF_OPEN。 */
    @TableField("circuit_status")
    private String circuitStatus;

    @TableField("circuit_open_until")
    private LocalDateTime circuitOpenUntil;

    /** 可信等级：LOW/MEDIUM/HIGH。 */
    @TableField("trust_level")
    private String trustLevel;

    /** 验证状态：VALID/INVALID/UNKNOWN。 */
    @TableField("validation_status")
    private String validationStatus;

    @TableField("last_validated_at")
    private LocalDateTime lastValidatedAt;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
