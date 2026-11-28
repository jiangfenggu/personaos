package com.personaos.social;

import com.personaos.ai.AiChatResult;
import com.personaos.ai.AiRouterService;
import com.personaos.approval.service.DraftService;
import com.personaos.cognition.CognitionEngine;
import com.personaos.config.RagProperties;
import com.personaos.context.ContextAssembler;
import com.personaos.context.ContextBlock;
import com.personaos.context.ContextBudget;
import com.personaos.context.ContextOptimizer;
import com.personaos.context.ContextPart;
import com.personaos.context.OptimizedContext;
import com.personaos.memory.longterm.service.LongTermMemoryService;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.persona.EnvironmentProvider;
import com.personaos.persona.PersonaService;
import com.personaos.rag.RagService;
import com.personaos.runtime.TaskStatus;
import com.personaos.runtime.TaskStep;
import com.personaos.security.SecurityFilter;
import com.personaos.wechat.service.ChatContextService;
import com.personaos.wechat.service.ChatMessageService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 执行普通社交回复路径的深 Module。
 *
 * <p>owner command 会在 {@link SocialMessageHandler} 中提前分流，本 Module
 * 只处理普通社交消息。它集中维护安全检查、消息持久化、认知决策、上下文准备、 AI 生成和草稿创建的顺序，让调用方只依赖一个稳定 Interface。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SocialReplyPipeline {

  private final SecurityFilter securityFilter;
  private final PersonaService personaService;
  private final AiRouterService aiRouterService;
  private final DraftService draftService;
  private final ChatMessageService chatMessageService;
  private final ChatContextService contextService;
  private final EnvironmentProvider envProvider;
  private final OwnerIdentityService ownerIdentityService;
  private final CognitionEngine cognitionEngine;
  private final LongTermMemoryService longTermMemoryService;
  private final ContextAssembler contextAssembler;
  private final ContextOptimizer contextOptimizer;
  private final RagService ragService;
  private final RagProperties ragProperties;
  private final com.personaos.approval.risk.RiskReviewService riskReviews;
  private final com.personaos.memory.longterm.service.MemorySubjectResolver subjects;

  /**
   * 执行普通社交回复流程。
   *
   * @param message 平台无关入站消息
   * @param taskId 当前异步任务 ID，可为空
   * @return 流程处理结果
   */
  public Result handle(IncomingMessage message, String taskId) {
    return handleInternal(message, taskId, null);
  }

  /** 生产入口显式携带执行凭据，不能从 taskId 重新读取并借用另一 Worker 的租约。 */
  public Result handleClaimed(IncomingMessage message, com.personaos.agent.TaskRunContext context) {
    return handleInternal(message, context.taskId(), context);
  }

  private Result handleInternal(
      IncomingMessage message, String taskId, com.personaos.agent.TaskRunContext context) {
    SecurityFilter.FilterResult filterResult = securityFilter.check(message);
    if (!filterResult.passed()) {
      log.info("[social-reply] security rejected reason={}", filterResult.reason());
      return Result.failed(filterResult.reason());
    }

    recordUserMessage(message, context);

    CognitionEngine.Decision decision =
        cognitionEngine.decide(message, ownerIdentityService.ownerIdFor(message.getChannel()));

    if (decision.isRejected()) {
      log.info("[social-reply] cognition rejected reason={}", decision.reason());
      return Result.failed(decision.reason());
    }

    if (decision.isSuspended() && !riskReviews.approved(context)) {
      log.info("[social-reply] cognition suspended reason={}", decision.reason());
      return Result.suspended(TaskStep.RISK_REVIEW, decision.reason());
    }

    return processAndGenerateDraft(message, decision.suggestedPath(), taskId, context);
  }

  private Result processAndGenerateDraft(
      IncomingMessage message,
      String suggestedPath,
      String taskId,
      com.personaos.agent.TaskRunContext context) {
    try {
      Map<String, Object> env = envProvider.getCurrentEnv();
      String conversationId =
          com.personaos.channel.ConversationKey.of(ownerIdentityService.ownerKey(), message);
      String history = contextService.getRecentHistory(conversationId, 10);
      List<ContextBlock> memoryBlocks =
          longTermMemoryService.recallBlocksForMessage(message, 5, taskId);

      // 召回块 = 长期记忆 +（启用时）RAG 语义检索。RAG 默认关闭，失败已在内部 fail-open，不阻断回复。
      List<ContextBlock> recallBlocks = new ArrayList<>(memoryBlocks);
      if (ragProperties.isEnabled()) {
        recallBlocks.addAll(
            ragService.searchAsContextBlocks(
                message.getContent(), ragProperties.getTopK(), subjects.resolve(message)));
      }

      List<ContextBlock> contextBlocks = contextAssembler.socialBlocks(env, history, recallBlocks);
      List<ContextPart> contextParts = contextAssembler.assembleParts(contextBlocks);
      OptimizedContext optimizedContext =
          contextOptimizer.optimize(
              ownerIdentityService.ownerKey(),
              conversationId,
              contextParts,
              ContextBudget.defaults(8_000));
      String complexContext = optimizedContext.prompt();
      log.info(
          "[social-reply] context optimized taskId={} tier={} tokensBefore={} tokensAfter={}"
              + " replacements={} cacheHits={}",
          taskId,
          optimizedContext.tier(),
          optimizedContext.tokensBefore(),
          optimizedContext.tokensAfter(),
          optimizedContext.replacementCount(),
          optimizedContext.cacheHitCount());

      String systemPrompt =
          personaService.buildSocialSystemPrompt(message.getFromName(), complexContext);
      AiChatResult aiResult =
          aiRouterService.chat(suggestedPath, systemPrompt, message.getContent());
      if (!aiResult.success()) {
        // 兜底文案进草稿是可接受的（主人审批时能看到并拒绝），但要留痕便于排查。
        log.warn("[social-reply] AI unavailable, draft holds fallback text taskId={}", taskId);
      }

      String draftId =
          context != null
              ? draftService.saveDraft(context, message, aiResult.reply(), aiResult.route())
              : draftService.saveDraftAndNotify(
                  message.getChannel(),
                  taskId,
                  message.getFromId(),
                  message.getFromName(),
                  message.getContent(),
                  aiResult.reply(),
                  aiResult.route());
      return Result.awaitingApproval(draftId);
    } catch (Exception e) {
      log.error("[social-reply] draft generation failed", e);
      return Result.failed(e.getMessage());
    }
  }

  /**
   * 记录审计或状态（UserMessage）。
   *
   * @param message 参数
   */
  private void recordUserMessage(
      IncomingMessage message, com.personaos.agent.TaskRunContext context) {
    try {
      var saved =
          context == null
              ? chatMessageService.saveUserMessage(message)
              : chatMessageService.saveUserMessage(message, context);
      try {
        longTermMemoryService.rememberUserMessage(message, saved == null ? null : saved.getId());
      } catch (Exception memoryError) {
        log.warn(
            "[social-reply] long-term memory write failed fromId={} reason={}",
            message.getFromId(),
            memoryError.getMessage());
      }
    } catch (Exception e) {
      if (context != null)
        throw e; // A failed lease-protected write must stop execution, not continue with side
                 // effects.
      log.warn(
          "[social-reply] chat message persistence failed fromId={} reason={}",
          message.getFromId(),
          e.getMessage());
    }
  }

  /**
   * 普通社交回复流程的处理结果。
   *
   * @param status 建议写入的任务生命周期状态
   * @param currentStep 建议写入的任务步骤
   * @param reason 失败、挂起或完成原因
   * @param draftId 进入 owner 审批时生成的草稿 ID
   */
  public record Result(TaskStatus status, TaskStep currentStep, String reason, String draftId) {
    /**
     * 构造失败流水线结果。
     *
     * @param reason 失败原因
     * @return 失败结果
     */
    public static Result failed(String reason) {
      return new Result(TaskStatus.FAILED, TaskStep.FAILED, reason, null);
    }

    /**
     * 构造挂起流水线结果。
     *
     * @param currentStep 当前步骤
     * @param reason 挂起原因
     * @return 挂起结果
     */
    public static Result suspended(TaskStep currentStep, String reason) {
      return new Result(TaskStatus.SUSPENDED, currentStep, reason, null);
    }

    /**
     * 构造等待审批的流水线结果。
     *
     * @param draftId 草稿 ID
     * @return 待审批结果
     */
    public static Result awaitingApproval(String draftId) {
      return new Result(
          TaskStatus.SUSPENDED,
          TaskStep.AWAITING_APPROVAL,
          "draft awaiting owner approval",
          draftId);
    }
  }
}
