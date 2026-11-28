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
 * AI 中转候选记录。
 *
 * <p>候选池承接手动录入、批量导入和未来爬虫发现的数据。候选验证通过后才能晋升为
 * {@link AiGatewayEndpoint}，避免不可信来源直接污染生产调用池。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("ai_gateway_candidate")
public class AiGatewayCandidate {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 来源类型：MANUAL/CRAWLER/IMPORT/SYNC。 */
    @TableField("source_type")
    private String sourceType;

    /** 来源内部 ID，例如爬虫任务 ID 或导入批次 ID。 */
    @TableField("source_id")
    private String sourceId;

    /** 发现该中转的来源地址，可为空。 */
    @TableField("source_url")
    private String sourceUrl;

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

    /** 状态：NEW/VALIDATING/VALID/INVALID/QUARANTINED/PROMOTED。 */
    @TableField("status")
    private String status;

    @TableField("validation_error")
    private String validationError;

    @TableField("latency_ms")
    private Integer latencyMs;

    @TableField("first_seen_at")
    private LocalDateTime firstSeenAt;

    @TableField("last_seen_at")
    private LocalDateTime lastSeenAt;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
