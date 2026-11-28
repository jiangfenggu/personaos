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
 * 假设规则候选。
 *
 * <p>对应系统说明模块 8"主动发现频繁行为模式，自动生成假设规则等待确认"。进化引擎从高稳定度事实和
 * 高成功率执行路径提炼候选规则写入本表，状态恒为 {@code PENDING_REVIEW}，<b>绝不自动生效</b>。
 * 主人通过治理接口确认后尝试提升来源事实或执行路径；完成记为 {@code ACTIVATED}，
 * 暂不能生效则保留 {@code APPROVED} 和原因，允许主人重试。</p>
 *
 * <p>这样设计的原因：自动学习的规则若直接生效，可能悄悄改变系统对消息的处理方式，违反"任何变更推送
 * 主人确认，支持一键回滚"的安全边界。因此候选规则与生效规则严格分离。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "hypothesis_rule", autoResultMap = true)
public class HypothesisRule {

    /** 候选规则主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** PersonaOS 主人标识，用于隔离不同 owner 的候选规则。 */
    @TableField("owner_id")
    private String ownerId;

    /** 规则类型：FACT_PATTERN（事实模式）/ PROCEDURAL_PATH（执行路径）。 */
    @TableField("rule_type")
    private String ruleType;

    /**
     * 去重键：同一 owner + ruleType + conditionKey 视为同一条候选。
     *
     * <p>把用于判重的语义（主体、内容或任务类型的规范化组合）固化成一列，
     * 让夜间任务的"已存在即跳过"用一次等值查询完成，而不是每次拆 JSON 比对。</p>
     */
    @TableField("condition_key")
    private String conditionKey;

    /** 触发条件，JSON 结构，例如 {"subjectType":"CONTACT","subjectId":"...","contentHint":"..."}。 */
    @TableField(value = "condition_json", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> conditionJson;

    /** 建议动作，JSON 结构，例如 {"suggestion":"回复风格=简短"}。 */
    @TableField(value = "action_json", typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> actionJson;

    /** 生成该候选所依据的记忆 ID，逗号分隔，保证可追溯。 */
    @TableField("evidence_memory_ids")
    private String evidenceMemoryIds;

    /** 候选置信度，来自证据的置信度/成功率。 */
    @TableField("confidence")
    private Double confidence;

    /** 候选状态：PENDING_REVIEW / APPROVED / REJECTED。 */
    @TableField("status")
    private String status;

    /** 主人确认/拒绝时间。 */
    @TableField("reviewed_at")
    private LocalDateTime reviewedAt;

    /** 候选被激活（提升为真实生效）的时间。仅 APPROVED 后成功激活时写入。 */
    @TableField("activated_at")
    private LocalDateTime activatedAt;

    /**
     * 激活结果说明。
     *
     * <p>记录"确认后生效"这一步实际做了什么，例如"来源事实已提升为主人确认（confidence=1.0）"
     * 或"执行路径已提升为高置信度确认路径"。激活失败时记录失败原因，便于审计与重试。</p>
     */
    @TableField("activation_note")
    private String activationNote;

    /** 生成时间。 */
    @TableField("created_at")
    private LocalDateTime createdAt;
}
