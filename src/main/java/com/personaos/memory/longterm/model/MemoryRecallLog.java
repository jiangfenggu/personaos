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
 * 长期记忆召回审计日志。
 *
 * <p>本实体映射到 {@code memory_recall_log} 表。每当长期记忆模块为一次消息处理尝试
 * 召回记忆时，{@code MemoryRecallLogStore.record(...)} 会写入一条日志，记录“谁在什么
 * 场景下召回了哪些记忆，以及召回上下文的安全预览”。</p>
 *
 * <p>主要使用位置：</p>
 * <ul>
 *     <li>{@code LongTermMemoryService} 在组装上下文后通过 {@code MemoryRecallLogStore} 写入日志。</li>
 *     <li>{@code MemoryGovernanceService} 和 {@code MemoryGovernanceController} 用它展示记忆治理审计记录。</li>
 *     <li>{@code DreamInputCollector} 会读取该表，{@code DreamEngine} 会根据空召回记录生成 {@code RECALL_GAP} 洞察。</li>
 * </ul>
 *
 * <p>安全边界：{@link #contextPreview} 只保存经过敏感信息过滤后的短预览，
 * {@link #recalledMemoryIds} 只保存记忆 ID 列表，不保存完整记忆内容。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "memory_recall_log", autoResultMap = true)
public class MemoryRecallLog {

    /**
     * {@code memory_recall_log.id}，数据库自增主键。
     *
     * <p>主要用于审计列表展示、做梦机制的 {@code source_refs.recallLogIds} 追溯，
     * 以及排查某次召回链路时定位原始日志。</p>
     */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /**
     * {@code memory_recall_log.task_id}，触发本次记忆召回的任务 ID。
     *
     * <p>该字段来自运行时任务，用于把一次记忆召回和具体任务串起来。治理接口支持按
     * {@code taskId} 查询召回日志。</p>
     */
    @TableField("task_id")
    private String taskId;

    /**
     * {@code memory_recall_log.owner_id}，PersonaOS 主人/租户标识。
     *
     * <p>同一个联系人在不同主人下可能有不同长期记忆，所有召回审计必须带上
     * {@code ownerId}，避免跨用户串数据。</p>
     */
    @TableField("owner_id")
    private String ownerId;

    /**
     * {@code memory_recall_log.subject_type}，记忆主体类型。
     *
     * <p>通常表示被记忆的对象类别，例如联系人、群、主人自身或其他稳定主体。
     * 它和 {@link #ownerId}、{@link #subjectId} 一起构成召回审计的主体维度。</p>
     */
    @TableField("subject_type")
    private String subjectType;

    /**
     * {@code memory_recall_log.subject_id}，记忆主体稳定 ID。
     *
     * <p>该字段不是平台原始 ID，而是长期记忆系统内部使用的稳定主体 ID。
     * 治理接口支持按 {@code subjectId} 查询召回日志。</p>
     */
    @TableField("subject_id")
    private String subjectId;

    /**
     * {@code memory_recall_log.channel}，消息来源渠道。
     *
     * <p>写入前会经过渠道归一化，例如微信、邮件、Slack 等渠道可以用统一枚举/字符串表示。
     * 它用于分析某个渠道上的召回质量和外部身份映射问题。</p>
     */
    @TableField("channel")
    private String channel;

    /**
     * {@code memory_recall_log.external_id}，渠道侧原始发送方 ID。
     *
     * <p>该字段保留平台原始 ID，便于把稳定主体 ID 和具体外部账号对应起来。
     * 注意它只用于审计和排查，不应该代替 {@link #subjectId} 作为长期记忆主键。</p>
     */
    @TableField("external_id")
    private String externalId;

    /**
     * {@code memory_recall_log.recalled_memory_ids}，本次实际召回到的记忆 ID 列表。
     *
     * <p>当前以英文逗号拼接 {@code memory_item.id}，例如 {@code 12,18,23}。
     * 空字符串表示本次召回没有命中长期记忆；做梦机制会统计这类空召回并可能生成
     * {@code RECALL_GAP} 洞察。</p>
     */
    @TableField("recalled_memory_ids")
    private String recalledMemoryIds;

    /**
     * {@code memory_recall_log.context_preview}，召回上下文的安全预览。
     *
     * <p>写入前会先经过敏感信息过滤，再截断到较短长度，用于排查“当时为什么这样召回”。
     * 这里不保存完整上下文，避免审计表变成隐私数据副本。</p>
     */
    @TableField("context_preview")
    private String contextPreview;

    /**
     * {@code memory_recall_log.metadata_json}，召回过程的结构化补充信息。
     *
     * <p>当前写入的常见键包括：</p>
     * <ul>
     *     <li>{@code hasContext}：本次召回是否有上下文文本。</li>
     *     <li>{@code memoryCount}：召回到的记忆数量。</li>
     *     <li>{@code group}：消息是否来自群聊场景。</li>
     * </ul>
     *
     * <p>字段使用 JSONB 保存，后续可以追加模型版本、召回策略、topK 等审计信息。</p>
     */
    @TableField(value = "metadata_json", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> metadataJson;

    /**
     * {@code memory_recall_log.created_at}，日志创建时间。
     *
     * <p>治理列表和做梦输入收集都会按该字段倒序或按时间窗口查询。</p>
     */
    @TableField("created_at")
    private LocalDateTime createdAt;
}
