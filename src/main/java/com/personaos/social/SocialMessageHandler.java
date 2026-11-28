package com.personaos.social;

import com.personaos.approval.service.DraftService;
import com.personaos.approval.service.OwnerCommandDetector;
import com.personaos.model.IncomingMessage;
import com.personaos.runtime.TaskStatus;
import com.personaos.runtime.TaskStep;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 平台无关社交消息的入口 Module。
 *
 * <p>该入口只保留 owner command 分流，并把普通社交回复路径交给 {@link SocialReplyPipeline}。任务状态仍通过返回值交给运行时落库，避免 handler
 * 直接拥有任务状态持久化职责。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SocialMessageHandler {

  private final DraftService draftService;
  private final OwnerCommandDetector ownerCommandDetector;
  private final SocialReplyPipeline socialReplyPipeline;

  /**
   * 社交消息处理结果。
   *
   * @param status 建议写入的任务生命周期状态
   * @param currentStep 建议写入的任务步骤
   * @param reason 失败、挂起或完成原因
   * @param draftId 进入 owner 审批时生成的草稿 ID
   */
  public record HandleResult(
      TaskStatus status, TaskStep currentStep, String reason, String draftId) {
    /**
     * 构造成功完成结果。
     *
     * @param reason 完成说明
     * @return 完成结果
     */
    public static HandleResult done(String reason) {
      return new HandleResult(TaskStatus.DONE, TaskStep.COMPLETED, reason, null);
    }

    /**
     * 构造失败结果。
     *
     * @param reason 失败原因
     * @return 失败结果
     */
    public static HandleResult failed(String reason) {
      return new HandleResult(TaskStatus.FAILED, TaskStep.FAILED, reason, null);
    }

    /**
     * 构造挂起结果（等待后续恢复）。
     *
     * @param currentStep 当前步骤
     * @param reason 挂起原因
     * @return 挂起结果
     */
    public static HandleResult suspended(TaskStep currentStep, String reason) {
      return new HandleResult(TaskStatus.SUSPENDED, currentStep, reason, null);
    }

    /**
     * 构造等待审批结果。
     *
     * @param draftId 草稿 ID
     * @return 待审批结果
     */
    public static HandleResult awaitingApproval(String draftId) {
      return new HandleResult(
          TaskStatus.SUSPENDED,
          TaskStep.AWAITING_APPROVAL,
          "draft awaiting owner approval",
          draftId);
    }
  }

  /**
   * 处理一条不带任务 ID 的社交消息。
   *
   * @param message 平台无关入站消息
   * @return 处理结果
   */
  public HandleResult handle(IncomingMessage message) {
    return handle(message, null);
  }

  /**
   * 处理一条社交消息并返回任务状态建议。
   *
   * @param message 平台无关入站消息
   * @param taskId 当前异步任务 ID，可为空
   * @return 处理结果
   */
  public HandleResult handle(IncomingMessage message, String taskId) {
    log.info("[social-handler] received message channel={} task={}", message.getChannel(), taskId);

    if (ownerCommandDetector.isOwnerCommand(message)) {
      handleOwnerCommand(message);
      return HandleResult.done("owner command handled");
    }

    return toHandleResult(socialReplyPipeline.handle(message, taskId));
  }

  /** 已领取任务使用显式执行上下文；原始消息不进入普通日志。 */
  public HandleResult handleClaimed(
      IncomingMessage message, com.personaos.agent.TaskRunContext context) {
    if (ownerCommandDetector.isOwnerCommand(message)) {
      handleOwnerCommand(message);
      return HandleResult.done("owner command handled");
    }
    return toHandleResult(socialReplyPipeline.handleClaimed(message, context));
  }

  /**
   * 处理请求或事件（OwnerCommand）。
   *
   * @param message 参数
   */
  private void handleOwnerCommand(IncomingMessage message) {
    String result =
        draftService.handleOwnerCommand(
            message.getChannel(), message.getFromId(), message.getContent());
    log.info("[social-handler] owner command handled result={}", result);
  }

  private HandleResult toHandleResult(SocialReplyPipeline.Result result) {
    return new HandleResult(
        result.status(), result.currentStep(), result.reason(), result.draftId());
  }

  /**
   * 生成预览。
   *
   * @param content 参数
   * @return 返回值
   */
  private String preview(String content) {
    if (content == null) {
      return "";
    }
    return content.substring(0, Math.min(20, content.length()));
  }
}
