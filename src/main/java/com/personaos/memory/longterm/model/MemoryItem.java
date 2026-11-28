package com.personaos.memory.longterm.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.personaos.infra.JsonMapTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 长期记忆原子条目。
 *
 * <p>该实体对应记忆设计文档中的 M2 原子事实层。每条记录应尽量只表达一个
 * 高价值事实、偏好或约束，例如“以后回复我都简短一点”或“涉及付款必须先确认”。
 * 这样做的原因是：原子事实比整段聊天摘要更容易去重、失效、追证和重新组合。</p>
 *
 * <p>当前一期先使用字符串字段表达主体类型、记忆类型和状态，避免在模型还未稳定时
 * 引入过多枚举迁移成本。等长期记忆写入策略、召回策略稳定后，可以再逐步收口为
 * 正式枚举或字典表。</p>
 *
 * @see MemoryEvidence
 * @see MemoryProfile
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "memory_item", autoResultMap = true)
public class MemoryItem {

    /** 记忆主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** PersonaOS 主人或租户标识，用于隔离不同 owner 的长期记忆。 */
    @TableField("owner_id")
    private String ownerId;

    /** 记忆主体类型，例如 OWNER、CONTACT、GROUP。 */
    @TableField("subject_type")
    private String subjectType;

    /** 记忆主体 ID，一期使用“通道:外部ID”格式，后续可替换为统一联系人 ID。 */
    @TableField("subject_id")
    private String subjectId;

    /** 记忆类型，例如 FACT、PROFILE_HINT、WORKING_SUMMARY。 */
    @TableField("memory_type")
    private String memoryType;

    /** 记忆作用域，例如 USER、SESSION、TASK。 */
    @TableField("scope_type")
    private String scopeType;

    /** 作用域 ID，例如会话 ID、群组 ID 或任务 ID。 */
    @TableField("scope_id")
    private String scopeId;

    /** 原子事实正文，应保持短、明确、可审阅。 */
    @TableField("content")
    private String content;

    /** 便于列表展示、重排和画像聚合的简短摘要。 */
    @TableField("summary")
    private String summary;

    /**
     * 结构化扩展属性。
     *
     * <p>一期用 JSONB 存放来源通道、提取规则、联系人名称等辅助信息，保持主表结构稳定。
     * 后续如果某些属性成为高频过滤条件，再提升为独立列或单独索引表。</p>
     */
    @TableField(value = "attributes_json", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> attributesJson;

    /** 重要性分数，建议范围 0 到 1，用于召回排序。 */
    @TableField("importance_score")
    private Double importanceScore;

    /** 置信度分数，建议范围 0 到 1，重复证据命中时会逐步抬升。 */
    @TableField("confidence_score")
    private Double confidenceScore;

    /** 命中的证据条数，用于画像聚合和记忆可信度判断。 */
    @TableField("source_count")
    private Integer sourceCount;

    /** 记忆状态，例如 ACTIVE、SUPERSEDED、DELETED、CONFLICTED。 */
    @TableField("status")
    private String status;

    /** 最近一次被召回命中的时间，用于遗忘时的访问衰减评分；从未召回时为空。 */
    @TableField("last_accessed_at")
    private LocalDateTime lastAccessedAt;

    /** 累计被召回命中次数，用于遗忘时的访问衰减评分。 */
    @TableField("access_count")
    private Integer accessCount;

    /** 记忆开始生效时间，为后续时间性记忆和冲突处理预留。 */
    @TableField("valid_from")
    private LocalDateTime validFrom;

    /** 记忆失效时间；一期通常为空，后续 supersede 时可写入。 */
    @TableField("valid_to")
    private LocalDateTime validTo;

    /** 首次写入时间。 */
    @TableField("created_at")
    private LocalDateTime createdAt;

    /** 最近更新时间。 */
    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
