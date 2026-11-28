package com.personaos.content;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.config.PersonaProperties;
import com.personaos.mcp.ToolApprovalDecisionEvent;
import com.personaos.runtime.TaskCheckpointStore;
import com.personaos.runtime.TaskSnapshotStore;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 内容 Agent 的工具审批结果回写器。
 *
 * <p>内容流水线发起视频生成或发布时，外部写动作会先进入 MCP 工具审批队列。主人批准后， {@code ToolApprovalService} 负责执行工具并发布 {@link
 * ToolApprovalDecisionEvent}； 本监听器只处理其中属于内容 Agent 的事件，把执行结果回写到 {@code content_piece} 和 {@code
 * task_checkpoint}，并在所有等待点解决后恢复原任务。三者在同一事务内更新。 它不直接调用外部平台，也不重新执行工具；丢失事件由
 * ContentApprovalReconcileJob 补偿。
 *
 * <p>这里刻意放在内容模块，而不是把内容逻辑写进 MCP 层：MCP 层只负责安全审批和工具执行， 业务状态如何推进应由业务模块自己决定，避免后续新增研究/执行类工具时把审批服务写成大杂烩。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContentToolApprovalListener {

  private static final String CONTENT_AGENT = "content";

  private final ContentPieceMapper contentPieceMapper;
  private final TaskCheckpointStore checkpointStore;
  private final PersonaProperties personaProperties;
  private final TaskSnapshotStore snapshotStore;

  /**
   * 处理工具审批完成事件。
   *
   * <p>只有 {@code agentName=content} 且 pending id 能匹配到内容片段时才会更新业务状态。 这保证其它 Agent 的工具审批不会被误写入内容表。
   *
   * @param event 工具审批完成事件
   */
  @EventListener
  @Transactional
  public void onToolApprovalDecision(ToolApprovalDecisionEvent event) {
    if (event == null || !CONTENT_AGENT.equals(event.agentName()) || event.pendingId() == null) {
      return;
    }
    // 与 ContentWriteStore 同样先锁任务再锁内容，结果回写与 Worker 提交等待点不能交叉覆盖。
    if (StringUtils.hasText(event.taskId())) snapshotStore.lockForBusiness(event.taskId());
    if (isVideoTool(event.toolName())) {
      updateVideoResult(event);
      return;
    }
    if (isPublishTool(event.toolName())) {
      updatePublishResult(event);
    }
  }

  /**
   * 更新状态（VideoResult）。
   *
   * @param event 参数
   */
  private void updateVideoResult(ToolApprovalDecisionEvent event) {
    ContentPiece piece =
        contentPieceMapper.selectOne(
            new LambdaQueryWrapper<ContentPiece>()
                .eq(ContentPiece::getVideoPendingId, event.pendingId())
                .last("LIMIT 1 FOR UPDATE"));
    if (piece == null) {
      log.warn(
          "[content] video approval result ignored, piece not found pendingId={}",
          event.pendingId());
      return;
    }
    if (!canApply(event, ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED)) {
      return;
    }
    piece.setUpdatedAt(LocalDateTime.now());
    if (event.success()) {
      piece.setVideoUrl(event.resultContent());
      piece.setStatus(ContentPipelineService.STATUS_VIDEO_REQUESTED);
      contentPieceMapper.updateById(piece);
      saveCheckpoint(
          event,
          ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED,
          TaskCheckpointStore.STATUS_DONE,
          "AWAIT_PUBLISH_APPROVAL",
          "videoResult",
          safe(event.resultContent()));
    } else {
      piece.setStatus(ContentPipelineService.STATUS_FAILED);
      contentPieceMapper.updateById(piece);
      saveCheckpoint(
          event,
          ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED,
          TaskCheckpointStore.STATUS_FAILED,
          null,
          "error",
          failureReason(event));
    }
    log.info(
        "[content] video approval applied piece={} pendingId={} success={}",
        piece.getId(),
        event.pendingId(),
        event.success());
    resumeIfResolved(event.taskId());
  }

  /**
   * 更新状态（PublishResult）。
   *
   * @param event 参数
   */
  private void updatePublishResult(ToolApprovalDecisionEvent event) {
    ContentPiece piece =
        contentPieceMapper.selectOne(
            new LambdaQueryWrapper<ContentPiece>()
                .eq(ContentPiece::getPublishPendingId, event.pendingId())
                .last("LIMIT 1 FOR UPDATE"));
    if (piece == null) {
      log.warn(
          "[content] publish approval result ignored, piece not found pendingId={}",
          event.pendingId());
      return;
    }
    if (!canApply(event, ContentPipelineService.STEP_PUBLISH_APPROVAL_REQUESTED)) {
      return;
    }
    piece.setUpdatedAt(LocalDateTime.now());
    if (event.success()) {
      piece.setPublishUrl(event.resultContent());
      piece.setStatus(ContentPipelineService.STATUS_PUBLISHED);
      contentPieceMapper.updateById(piece);
      saveCheckpoint(
          event,
          ContentPipelineService.STEP_PUBLISH_APPROVAL_REQUESTED,
          TaskCheckpointStore.STATUS_DONE,
          null,
          "publishResult",
          safe(event.resultContent()));
    } else {
      piece.setStatus(ContentPipelineService.STATUS_FAILED);
      contentPieceMapper.updateById(piece);
      saveCheckpoint(
          event,
          ContentPipelineService.STEP_PUBLISH_APPROVAL_REQUESTED,
          TaskCheckpointStore.STATUS_FAILED,
          null,
          "error",
          failureReason(event));
    }
    log.info(
        "[content] publish approval applied piece={} pendingId={} success={}",
        piece.getId(),
        event.pendingId(),
        event.success());
    resumeIfResolved(event.taskId());
  }

  /** 只消费已落库的等待点；通知早于 checkpoint 时交给定时对账。 重复视频事件不能把已经等待发布的任务重新唤醒，也不能覆盖较新的内容状态。 */
  private boolean canApply(ToolApprovalDecisionEvent event, String step) {
    if (!StringUtils.hasText(event.taskId())) {
      return true;
    }
    var checkpoint = checkpointStore.find(event.taskId(), step);
    if (checkpoint == null) {
      return false;
    }
    if (!TaskCheckpointStore.STATUS_SUSPENDED.equals(checkpoint.getStatus())) {
      resumeIfResolved(event.taskId());
      return false;
    }
    return true;
  }

  /** 只在所有等待点已解决时恢复；READY 持久化后由 Dispatcher 兜底调度。 */
  private void resumeIfResolved(String taskId) {
    if (StringUtils.hasText(taskId)
        && checkpointStore.listByTask(taskId).stream()
            .noneMatch(cp -> TaskCheckpointStore.STATUS_SUSPENDED.equals(cp.getStatus()))) {
      snapshotStore.resumeForDispatch(taskId);
    }
  }

  /**
   * 写入审批结果断点。
   *
   * <p>部分历史审批可能没有 taskId。没有 taskId 时仍然会更新 {@code content_piece}， 但不会写断点，避免制造无法关联任务的 checkpoint。
   *
   * @param event 工具审批完成事件
   * @param stepKey 断点步骤键
   * @param status 断点状态
   * @param nextStepKey 下一步建议
   * @param valueKey 结果字段名
   * @param value 结果字段值
   */
  private void saveCheckpoint(
      ToolApprovalDecisionEvent event,
      String stepKey,
      String status,
      String nextStepKey,
      String valueKey,
      String value) {
    if (!StringUtils.hasText(event.taskId())) {
      return;
    }
    Map<String, Object> payload = new HashMap<>();
    payload.put("pendingToolCallId", event.pendingId());
    payload.put("toolName", event.toolName());
    payload.put(valueKey, value);
    checkpointStore.save(event.taskId(), CONTENT_AGENT, stepKey, status, payload, nextStepKey);
  }

  /**
   * 判断条件（VideoTool）。
   *
   * @param toolName 参数
   * @return 返回值
   */
  private boolean isVideoTool(String toolName) {
    return StringUtils.hasText(toolName)
        && toolName.equals(personaProperties.getContent().getVideoToolName());
  }

  /**
   * 判断条件（PublishTool）。
   *
   * @param toolName 参数
   * @return 返回值
   */
  private boolean isPublishTool(String toolName) {
    return StringUtils.hasText(toolName)
        && toolName.equals(personaProperties.getContent().getPublishToolName());
  }

  /**
   * 执行内部方法 failureReason。
   *
   * @param event 参数
   * @return 返回值
   */
  private String failureReason(ToolApprovalDecisionEvent event) {
    if ("REJECTED".equals(event.status())) {
      return "rejected by owner";
    }
    return safe(event.resultContent());
  }

  /**
   * 执行内部方法 safe。
   *
   * @param value 参数
   * @return 返回值
   */
  private String safe(String value) {
    return value == null ? "" : value;
  }
}
