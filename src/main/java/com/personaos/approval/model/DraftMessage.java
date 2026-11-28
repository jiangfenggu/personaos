package com.personaos.approval.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 草稿审批持久化记录。
 *
 * <p>Redis 只保存有 TTL 的活动草稿缓存；本实体对应 PostgreSQL 的 {@code draft_message} 表，是草稿审批状态、过期时间和发送结果的事实源。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("draft_message")
public class DraftMessage {
  /** 同一个业务任务只能产生一个有效回复草稿；随机 draftId 本身不能防止重跑。 */
  private String operationKey;

  /** 管理端的乐观并发版本，发送尝试另用 sendAttempt 绑定核对。 */
  private Long version;

  private String sendAttempt;

  /** 草稿 ID，由系统生成并展示给主人用于 y/n/e 审批命令。 */
  @TableId(value = "draft_id", type = IdType.INPUT)
  private String draftId;

  /** 关联任务 ID，用于审批后恢复或结束 task_snapshot 中的任务。 */
  @TableField("task_id")
  private String taskId;

  /** 最终发送通道，例如 WECHAT、TELEGRAM、FEISHU。 */
  @TableField("channel")
  private String channel;

  /** 回复目标在对应通道里的外部 ID。 */
  @TableField("to_id")
  private String toId;

  /** 回复目标展示名。 */
  @TableField("to_name")
  private String toName;

  /** 触发本草稿的原始用户消息。 */
  @TableField("original_content")
  private String originalContent;

  /** 待主人审批或编辑后的最终候选回复。 */
  @TableField("draft_content")
  private String draftContent;

  /** 草稿状态：PENDING/SENT/EDITED_AND_SENT/REJECTED/EXPIRED/NOTIFY_FAILED。 */
  @TableField("status")
  private String status;

  /** 草稿创建时间。 */
  @TableField("created_at")
  private LocalDateTime createdAt;

  /** 草稿审批截止时间。 */
  @TableField("expires_at")
  private LocalDateTime expiresAt;

  /** 主人批准时间。 */
  @TableField("approved_at")
  private LocalDateTime approvedAt;

  /** 草稿被处理为终态的时间。 */
  @TableField("handled_at")
  private LocalDateTime handledAt;

  /** 生成草稿所用的 AI 路由或执行路径。 */
  @TableField("execution_path")
  private String executionPath;
}
