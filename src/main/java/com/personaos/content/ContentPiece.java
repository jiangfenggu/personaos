package com.personaos.content;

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
 * 内容 Agent 产出的内容片段。
 *
 * <p>它记录内容流水线从选题、脚本、视频审批到发布审批的可恢复状态。脚本属于内部生成； 视频合成和发布属于外部动作，必须通过 MCP 工具审批链路执行，因此这里只保存审批记录 ID
 * 和工具返回结果，不在实体中直接触发外部调用。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("content_piece")
public class ContentPiece {
  /** 内容生成业务键；与脚本断点在同一短事务中写入。 */
  private String operationKey;

  @TableId(value = "id", type = IdType.AUTO)
  private Long id;

  @TableField("topic")
  private String topic;

  @TableField("script")
  private String script;

  /**
   * 状态：SCRIPT_READY/VIDEO_PENDING_APPROVAL/VIDEO_REQUESTED/PUBLISH_PENDING_APPROVAL/PUBLISHED/FAILED。
   */
  @TableField("status")
  private String status;

  /** 目标发布平台，MVP 暂为空。 */
  @TableField("platform")
  private String platform;

  /** 视频合成工具返回的视频 URL 或资产标识。 */
  @TableField("video_url")
  private String videoUrl;

  /** 发布工具返回的公开 URL 或发布记录标识。 */
  @TableField("publish_url")
  private String publishUrl;

  /** 视频生成工具审批记录 ID。 */
  @TableField("video_pending_id")
  private Long videoPendingId;

  /** 发布工具审批记录 ID。 */
  @TableField("publish_pending_id")
  private Long publishPendingId;

  /** 生成脚本所用的 AI 模型路由。 */
  @TableField("route")
  private String route;

  @TableField("created_at")
  private LocalDateTime createdAt;

  @TableField("updated_at")
  private LocalDateTime updatedAt;
}
