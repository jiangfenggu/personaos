package com.personaos.content;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.ai.AiChatResult;
import com.personaos.ai.AiRouterService;
import com.personaos.config.PersonaProperties;
import com.personaos.mcp.McpToolResult;
import com.personaos.mcp.McpToolService;
import com.personaos.runtime.TaskCheckpointStore;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 内容变现流水线服务（系统说明模块 5 的起步）。
 *
 * <p>按"脚本 → 视频审批 → 发布审批"推进；批准视频后恢复原任务并进入发布审批， 发布仍须经过 MCP/ToolGuard 的独立授权。已完成断点恢复时跳过对应工具调用。
 * 脚本始终使用客观中立提示，不调用社交人格配置。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContentPipelineService {

  /** 脚本已生成，等待后续视频动作。 */
  public static final String STATUS_SCRIPT_READY = "SCRIPT_READY";

  /** 已创建视频生成工具审批，等待主人批准。 */
  public static final String STATUS_VIDEO_PENDING_APPROVAL = "VIDEO_PENDING_APPROVAL";

  /** 视频生成已请求或已由外部工具处理。 */
  public static final String STATUS_VIDEO_REQUESTED = "VIDEO_REQUESTED";

  /** 已创建发布工具审批，等待主人批准。 */
  public static final String STATUS_PUBLISH_PENDING_APPROVAL = "PUBLISH_PENDING_APPROVAL";

  /** 内容已发布。 */
  public static final String STATUS_PUBLISHED = "PUBLISHED";

  /** 内容流水线失败。 */
  public static final String STATUS_FAILED = "FAILED";

  /** 断点：脚本已生成。 */
  public static final String STEP_SCRIPT_GENERATED = "SCRIPT_GENERATED";

  /** 断点：视频审批已创建。 */
  public static final String STEP_VIDEO_APPROVAL_REQUESTED = "VIDEO_APPROVAL_REQUESTED";

  /** 断点：发布审批已创建。 */
  public static final String STEP_PUBLISH_APPROVAL_REQUESTED = "PUBLISH_APPROVAL_REQUESTED";

  /** 中立脚本提示：不带任何人格/人设，区别于社交回复的人格 prompt。 */
  private static final String NEUTRAL_SCRIPT_PROMPT =
      "你是短视频口播脚本撰稿人。根据给定选题，写一段 150-300 字、结构清晰、客观中立的口播脚本。" + "不要使用任何人格化语气或第一人称人设，只输出脚本正文。";

  private static final int MAX_RECENT = 60;

  private final AiRouterService aiRouterService;
  private final ContentPieceMapper contentPieceMapper;
  private final McpToolService mcpToolService;
  private final TaskCheckpointStore checkpointStore;
  private final PersonaProperties personaProperties;
  private final ObjectMapper objectMapper;
  private final ContentWriteStore writeStore;

  /**
   * 按选题生成脚本并落库。
   *
   * @param topic 选题
   * @return 已落库的内容片段（status=SCRIPT_READY）
   */
  public ContentPiece produce(String topic) {
    return produce(null, topic).piece();
  }

  /**
   * 执行内容生产主流程：生成脚本并创建视频生成审批。
   *
   * <p>脚本生成是内部 L2 草稿动作，可以直接落库；视频合成属于外部写动作， 本方法只通过 {@link McpToolService} 创建待审批工具调用并挂起任务，不直接执行。
   *
   * @param taskId 运行时任务 ID，可为空；为空时只生成脚本，不写断点
   * @param topic 内容选题
   * @return 内容编排结果
   */
  public ContentWorkflowResult produce(String taskId, String topic) {
    return produceInternal(null, taskId, topic);
  }

  /** 已领取任务入口；租约标识一路传到业务写入，绝不从数据库反查其他执行者的凭据。 */
  public ContentWorkflowResult produceClaimed(
      com.personaos.agent.TaskRunContext context, String topic) {
    return produceInternal(context, context.taskId(), topic);
  }

  private ContentWorkflowResult produceInternal(
      com.personaos.agent.TaskRunContext context, String taskId, String topic) {
    ContentPiece piece = existingPieceFromCheckpoint(taskId);
    if (piece == null) {
      piece = generateScript(context, taskId, topic);
    }
    if (!StringUtils.hasText(taskId)) {
      return ContentWorkflowResult.done(piece, "content script ready id=" + piece.getId());
    }
    // 审批结果回写器会把同一个断点从 SUSPENDED 推进为 DONE/FAILED。
    // 因此这里不能只判断“断点是否存在”，必须按断点状态决定恢复行为。
    var videoCheckpoint = checkpointStore.find(taskId, STEP_VIDEO_APPROVAL_REQUESTED);
    if (videoCheckpoint != null) {
      if (TaskCheckpointStore.STATUS_SUSPENDED.equals(videoCheckpoint.getStatus())) {
        return ContentWorkflowResult.suspended(
            piece,
            piece.getVideoPendingId(),
            "video generation pending owner approval: " + piece.getVideoPendingId());
      }
      if (TaskCheckpointStore.STATUS_DONE.equals(videoCheckpoint.getStatus())) {
        return publishInternal(context, taskId, piece.getId(), piece.getPlatform());
      }
      if (TaskCheckpointStore.STATUS_FAILED.equals(videoCheckpoint.getStatus())) {
        return ContentWorkflowResult.failed(piece, "video request failed");
      }
    }
    ContentWorkflowResult video = requestVideoApproval(context, taskId, piece);
    return video.status() == WorkflowStatus.DONE
        ? publishInternal(context, taskId, piece.getId(), piece.getPlatform())
        : video;
  }

  /**
   * 为已有内容片段创建发布审批。
   *
   * <p>发布属于外部写动作，必须走 MCP 审批。该方法只负责编排审批和断点，不绕过 ToolGuard。
   *
   * @param taskId 运行时任务 ID
   * @param contentPieceId 内容片段 ID
   * @param platform 目标平台；为空时使用默认平台
   * @return 内容编排结果
   */
  public ContentWorkflowResult requestPublishApproval(
      String taskId, Long contentPieceId, String platform) {
    return publishInternal(null, taskId, contentPieceId, platform);
  }

  public ContentWorkflowResult publishClaimed(
      com.personaos.agent.TaskRunContext context, Long contentPieceId, String platform) {
    return publishInternal(context, context.taskId(), contentPieceId, platform);
  }

  private ContentWorkflowResult publishInternal(
      com.personaos.agent.TaskRunContext context,
      String taskId,
      Long contentPieceId,
      String platform) {
    ContentPiece piece = contentPieceMapper.selectById(contentPieceId);
    if (piece == null) {
      throw new IllegalArgumentException("内容片段不存在：" + contentPieceId);
    }
    // 发布审批同样可能被审批结果回写为 DONE/FAILED，恢复时需要避免重复创建发布审批。
    var publishCheckpoint = checkpointStore.find(taskId, STEP_PUBLISH_APPROVAL_REQUESTED);
    if (publishCheckpoint != null) {
      if (TaskCheckpointStore.STATUS_SUSPENDED.equals(publishCheckpoint.getStatus())) {
        return ContentWorkflowResult.suspended(
            piece,
            piece.getPublishPendingId(),
            "publish pending owner approval: " + piece.getPublishPendingId());
      }
      if (TaskCheckpointStore.STATUS_DONE.equals(publishCheckpoint.getStatus())) {
        return ContentWorkflowResult.done(piece, "content published id=" + piece.getId());
      }
      if (TaskCheckpointStore.STATUS_FAILED.equals(publishCheckpoint.getStatus())) {
        return ContentWorkflowResult.failed(piece, "publish request failed");
      }
    }
    String safePlatform =
        StringUtils.hasText(platform)
            ? platform.trim()
            : personaProperties.getContent().getDefaultPlatform();
    String args = publishArguments(piece, safePlatform);
    McpToolResult result =
        context == null
            ? mcpToolService.callTool(
                personaProperties.getContent().getPublishToolName(),
                args,
                taskId,
                "content",
                STEP_PUBLISH_APPROVAL_REQUESTED)
            : mcpToolService.callToolClaimed(
                personaProperties.getContent().getPublishToolName(),
                args,
                taskId,
                "content",
                STEP_PUBLISH_APPROVAL_REQUESTED,
                context,
                null,
                null);
    if (result.pendingId() != null) {
      piece.setPlatform(safePlatform);
      piece.setPublishPendingId(result.pendingId());
      piece.setStatus(STATUS_PUBLISH_PENDING_APPROVAL);
      piece.setUpdatedAt(LocalDateTime.now());
      commitStage(
          context,
          taskId,
          piece,
          STEP_PUBLISH_APPROVAL_REQUESTED,
          TaskCheckpointStore.STATUS_SUSPENDED,
          Map.of(
              "contentPieceId",
              piece.getId(),
              "pendingToolCallId",
              result.pendingId(),
              "toolName",
              personaProperties.getContent().getPublishToolName(),
              "platform",
              safePlatform),
          "AWAIT_PUBLISH_APPROVAL");
      return ContentWorkflowResult.suspended(
          piece, result.pendingId(), "publish pending owner approval: " + result.pendingId());
    }
    if (result.success()) {
      piece.setPlatform(safePlatform);
      piece.setPublishUrl(result.content());
      piece.setStatus(STATUS_PUBLISHED);
      piece.setUpdatedAt(LocalDateTime.now());
      commitStage(
          context,
          taskId,
          piece,
          STEP_PUBLISH_APPROVAL_REQUESTED,
          TaskCheckpointStore.STATUS_DONE,
          Map.of("contentPieceId", piece.getId()),
          null);
      return ContentWorkflowResult.done(piece, "content published id=" + piece.getId());
    }
    piece.setStatus(STATUS_FAILED);
    piece.setUpdatedAt(LocalDateTime.now());
    updatePiece(context, piece);
    return ContentWorkflowResult.failed(piece, "publish request failed: " + result.error());
  }

  private void updatePiece(com.personaos.agent.TaskRunContext context, ContentPiece piece) {
    if (context != null) writeStore.update(context, piece);
    else contentPieceMapper.updateById(piece);
  }

  private void commitStage(
      com.personaos.agent.TaskRunContext context,
      String taskId,
      ContentPiece piece,
      String key,
      String status,
      Map<String, Object> payload,
      String next) {
    if (context != null) writeStore.saveStage(context, piece, key, status, payload, next);
    else {
      contentPieceMapper.updateById(piece);
      checkpointStore.save(taskId, "content", key, status, payload, next);
    }
  }

  private void saveCheckpoint(
      com.personaos.agent.TaskRunContext context,
      String taskId,
      String key,
      String status,
      Map<String, Object> payload,
      String next) {
    if (context != null) writeStore.checkpoint(context, key, status, payload, next);
    else checkpointStore.save(taskId, "content", key, status, payload, next);
  }

  private ContentPiece generateScript(
      com.personaos.agent.TaskRunContext context, String taskId, String topic) {
    AiChatResult result = aiRouterService.chat(null, NEUTRAL_SCRIPT_PROMPT, "选题：" + topic);
    if (!result.success()) {
      // AI 全链失败时不能把"AI 暂时不可用"这类兜底文案当脚本落库，直接让本次生产失败。
      throw new IllegalStateException("script generation failed: " + result.reply());
    }
    ContentPiece piece =
        ContentPiece.builder()
            .topic(topic)
            .script(result.reply())
            .route(result.route())
            .status(STATUS_SCRIPT_READY)
            .createdAt(LocalDateTime.now())
            .updatedAt(LocalDateTime.now())
            .build();
    if (context != null) return writeStore.saveScript(context, piece);
    contentPieceMapper.insert(piece);
    log.info(
        "[content] script generated topic={} pieceId={} route={}",
        topic,
        piece.getId(),
        result.route());
    if (StringUtils.hasText(taskId)) {
      saveCheckpoint(
          context,
          taskId,
          STEP_SCRIPT_GENERATED,
          TaskCheckpointStore.STATUS_DONE,
          Map.of("contentPieceId", piece.getId(), "topic", topic, "route", result.route()),
          STEP_VIDEO_APPROVAL_REQUESTED);
    }
    return piece;
  }

  private ContentWorkflowResult requestVideoApproval(
      com.personaos.agent.TaskRunContext context, String taskId, ContentPiece piece) {
    String args = videoArguments(piece);
    McpToolResult result =
        context == null
            ? mcpToolService.callTool(
                personaProperties.getContent().getVideoToolName(),
                args,
                taskId,
                "content",
                STEP_VIDEO_APPROVAL_REQUESTED)
            : mcpToolService.callToolClaimed(
                personaProperties.getContent().getVideoToolName(),
                args,
                taskId,
                "content",
                STEP_VIDEO_APPROVAL_REQUESTED,
                context,
                null,
                null);
    if (result.pendingId() != null) {
      piece.setVideoPendingId(result.pendingId());
      piece.setStatus(STATUS_VIDEO_PENDING_APPROVAL);
      piece.setUpdatedAt(LocalDateTime.now());
      commitStage(
          context,
          taskId,
          piece,
          STEP_VIDEO_APPROVAL_REQUESTED,
          TaskCheckpointStore.STATUS_SUSPENDED,
          Map.of(
              "contentPieceId",
              piece.getId(),
              "pendingToolCallId",
              result.pendingId(),
              "toolName",
              personaProperties.getContent().getVideoToolName()),
          "AWAIT_VIDEO_APPROVAL");
      return ContentWorkflowResult.suspended(
          piece,
          result.pendingId(),
          "video generation pending owner approval: " + result.pendingId());
    }
    if (result.success()) {
      piece.setVideoUrl(result.content());
      piece.setStatus(STATUS_VIDEO_REQUESTED);
      piece.setUpdatedAt(LocalDateTime.now());
      commitStage(
          context,
          taskId,
          piece,
          STEP_VIDEO_APPROVAL_REQUESTED,
          TaskCheckpointStore.STATUS_DONE,
          Map.of("contentPieceId", piece.getId(), "videoResult", safe(result.content())),
          STEP_PUBLISH_APPROVAL_REQUESTED);
      return ContentWorkflowResult.done(piece, "video generation requested id=" + piece.getId());
    }
    piece.setStatus(STATUS_FAILED);
    piece.setUpdatedAt(LocalDateTime.now());
    commitStage(
        context,
        taskId,
        piece,
        STEP_VIDEO_APPROVAL_REQUESTED,
        TaskCheckpointStore.STATUS_FAILED,
        Map.of("contentPieceId", piece.getId(), "error", String.valueOf(result.error())),
        null);
    return ContentWorkflowResult.failed(piece, "video request failed: " + result.error());
  }

  private String safe(String value) {
    return value == null ? "" : value;
  }

  private ContentPiece existingPieceFromCheckpoint(String taskId) {
    if (!StringUtils.hasText(taskId)) {
      return null;
    }
    var checkpoint = checkpointStore.find(taskId, STEP_SCRIPT_GENERATED);
    if (checkpoint == null || checkpoint.getPayload() == null) {
      return null;
    }
    Object id = checkpoint.getPayload().get("contentPieceId");
    if (id == null) {
      return null;
    }
    return contentPieceMapper.selectById(Long.valueOf(String.valueOf(id)));
  }

  private String videoArguments(ContentPiece piece) {
    try {
      ObjectNode node = objectMapper.createObjectNode();
      node.put("contentPieceId", piece.getId());
      node.put("topic", piece.getTopic());
      node.put("script", piece.getScript());
      return objectMapper.writeValueAsString(node);
    } catch (Exception e) {
      throw new IllegalStateException("视频工具参数序列化失败", e);
    }
  }

  private String publishArguments(ContentPiece piece, String platform) {
    try {
      ObjectNode node = objectMapper.createObjectNode();
      node.put("contentPieceId", piece.getId());
      node.put("platform", platform);
      node.put("topic", piece.getTopic());
      node.put("script", piece.getScript());
      if (StringUtils.hasText(piece.getVideoUrl())) {
        node.put("videoUrl", piece.getVideoUrl());
      }
      return objectMapper.writeValueAsString(node);
    } catch (Exception e) {
      throw new IllegalStateException("发布工具参数序列化失败", e);
    }
  }

  /**
   * 最新一条内容片段，没有则返回 null。
   *
   * @return 最新内容片段；不存在时返回 null
   */
  public ContentPiece latest() {
    Page<ContentPiece> page =
        contentPieceMapper.selectPage(
            new Page<>(1, 1),
            new LambdaQueryWrapper<ContentPiece>().orderByDesc(ContentPiece::getCreatedAt));
    return page.getRecords().isEmpty() ? null : page.getRecords().get(0);
  }

  /**
   * 最近若干条内容片段。
   *
   * @param limit 返回条数上限
   * @return 最近内容片段列表
   */
  public List<ContentPiece> recent(int limit) {
    int safe = Math.max(1, Math.min(limit, MAX_RECENT));
    Page<ContentPiece> page =
        contentPieceMapper.selectPage(
            new Page<>(1, safe),
            new LambdaQueryWrapper<ContentPiece>().orderByDesc(ContentPiece::getCreatedAt));
    return page.getRecords();
  }

  /**
   * 内容流水线单次编排结果。
   *
   * @param piece 内容片段
   * @param status 运行结果状态
   * @param pendingToolCallId 待主人审批的工具调用 ID
   * @param reason 返回给运行时的摘要或挂起原因
   */
  public record ContentWorkflowResult(
      ContentPiece piece, WorkflowStatus status, Long pendingToolCallId, String reason) {

    /**
     * 创建已完成结果。
     *
     * @param piece 内容片段
     * @param reason 完成摘要
     * @return 已完成的内容编排结果
     */
    public static ContentWorkflowResult done(ContentPiece piece, String reason) {
      return new ContentWorkflowResult(piece, WorkflowStatus.DONE, null, reason);
    }

    /**
     * 创建等待主人审批的挂起结果。
     *
     * @param piece 内容片段
     * @param pendingToolCallId 待审批工具调用 ID
     * @param reason 挂起原因
     * @return 挂起的内容编排结果
     */
    public static ContentWorkflowResult suspended(
        ContentPiece piece, Long pendingToolCallId, String reason) {
      return new ContentWorkflowResult(piece, WorkflowStatus.SUSPENDED, pendingToolCallId, reason);
    }

    /**
     * 创建失败结果。
     *
     * @param piece 内容片段
     * @param reason 失败原因
     * @return 失败的内容编排结果
     */
    public static ContentWorkflowResult failed(ContentPiece piece, String reason) {
      return new ContentWorkflowResult(piece, WorkflowStatus.FAILED, null, reason);
    }
  }

  /** 内容流水线对运行时暴露的结果类型。 */
  public enum WorkflowStatus {
    /** 当前内容步骤已完成，任务可以结束或进入下一次任务。 */
    DONE,
    /** 当前内容步骤已创建审批，任务应挂起等待主人批准。 */
    SUSPENDED,
    /** 当前内容步骤失败，任务应进入 FAILED。 */
    FAILED
  }
}
