package com.personaos.memory;

import com.baomidou.mybatisplus.annotation.*;
import com.personaos.infra.JsonStringTypeHandler;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 程序记忆条目 — 只记录复杂任务的执行经验 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "procedural_memory", autoResultMap = true)
public class ProceduralMemory {
  private Integer semanticsVersion;
  private String goalHash;
  private String reuseNote;

  /** v2 经验只在同一主人域内复用；历史无域路径作为观察保留。 */
  private String ownerId;

  private Integer schemaVersion;
  private String pathHash;
  private Boolean confirmed;
  private Boolean reusable;
  private Long successCount;
  private Long failureCount;
  private Long totalDurationMs;
  private Long version;

  @TableId(value = "id", type = IdType.AUTO)
  private Long id;

  /** 任务类型（CONTENT_PRODUCTION / DATA_ANALYSIS / MULTI_STEP_EXECUTE） */
  @TableField("task_type")
  private String taskType;

  /** 任务目标描述（高层抽象） */
  @TableField("task_goal_summary")
  private String taskGoalSummary;

  /** 执行路径（JSON数组） */
  @TableField(value = "execution_path", typeHandler = JsonStringTypeHandler.class)
  private String executionPath;

  /** 步骤数，必须 >= 3 */
  @TableField("step_count")
  private Integer stepCount;

  /** 是否成功 */
  @TableField("success")
  private Boolean success;

  /** 置信度（0.0~1.0） */
  @TableField("confidence_score")
  @Builder.Default
  private Double confidenceScore = 0.5;

  /** 平均执行耗时（ms）- 修正为平均值概念 */
  @TableField("duration_ms")
  private Long durationMs;

  /** 平均消耗token数 */
  @TableField("token_used")
  private Integer tokenUsed;

  @TableField(value = "created_at", fill = FieldFill.INSERT)
  private LocalDateTime createdAt;
}
