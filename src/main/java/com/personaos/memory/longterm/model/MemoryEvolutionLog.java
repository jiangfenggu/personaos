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
 * 记忆进化决策审计。
 *
 * <p>进化引擎每做一次合并、遗忘或规则候选生成，都写一条日志，用于事后回答
 * “某条记忆为什么被遗忘 / 被并入了哪一条”。这解决了旧版进化直接改状态、
 * 无法追溯的问题。日志只记录决策事实，不参与召回，也不影响记忆本身。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "memory_evolution_log", autoResultMap = true)
public class MemoryEvolutionLog {

    /** 日志主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 进化动作：MERGE_EXACT / MERGE_SIMILAR / FORGET / PROPOSE_RULE。 */
    @TableField("action")
    private String action;

    /** 主记忆 ID：合并时是保留条，遗忘时是被遗忘条，规则候选时可为空。 */
    @TableField("memory_id")
    private Long memoryId;

    /**
     * 决策明细。
     *
     * <p>合并记录相似度、被并入的 id 列表、策略；遗忘记录 retentionScore 及四个分量；
     * 规则候选记录来源事实和规则摘要。用 JSONB 保持结构灵活。</p>
     */
    @TableField(value = "detail_json", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> detailJson;

    /** 记录时间。 */
    @TableField("created_at")
    private LocalDateTime createdAt;
}
