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
 * 高层记忆画像。
 *
 * <p>该实体对应记忆设计文档中的 M4 用户画像层。一期不做复杂图谱推理，
 * 只把当前主体的若干条活跃原子事实聚合成一个轻量 JSON 画像，供草稿生成前快速回读。
 * 画像不是事实来源本身，真正的事实和证据仍然保存在 {@link MemoryItem}
 * 和 {@link MemoryEvidence} 中。</p>
 *
 * <p>画像层的目标是降低 prompt 拼装成本，让上层业务不用每次理解所有原子事实。
 * 后续可以在这个表上继续扩展 tone preference、risk boundary、relationship tag
 * 等结构化字段。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "memory_profile", autoResultMap = true)
public class MemoryProfile {

    /** 画像主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** PersonaOS 主人或租户标识，用于隔离不同 owner 的画像。 */
    @TableField("owner_id")
    private String ownerId;

    /** 画像主体类型，例如 CONTACT、GROUP、OWNER。 */
    @TableField("subject_type")
    private String subjectType;

    /** 画像主体 ID。 */
    @TableField("subject_id")
    private String subjectId;

    /** 结构化画像内容，一期由规则型投影器生成。 */
    @TableField(value = "profile_json", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> profileJson;

    /** 聚合时使用到的记忆 ID，一期用逗号分隔文本保存，后续可迁移为 JSONB。 */
    @TableField("source_memory_ids")
    private String sourceMemoryIds;

    /** 画像版本号，每次重新投影后递增。 */
    @TableField("version")
    private Integer version;

    /** 最近更新时间。 */
    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
