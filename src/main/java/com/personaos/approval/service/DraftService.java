package com.personaos.approval.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.approval.mapper.DraftMessageMapper;
import com.personaos.approval.model.DraftMessage;
import com.personaos.channel.MessageChannelException;
import com.personaos.channel.MessageDeliveryService;
import com.personaos.channel.OutboundMessageResult;
import com.personaos.config.PersonaProperties;
import com.personaos.memory.ProceduralMemoryService;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.runtime.TaskEventStore;
import com.personaos.runtime.TaskSnapshotStore;
import com.personaos.runtime.TaskState;
import com.personaos.runtime.TaskStatus;
import com.personaos.runtime.TaskStep;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 草稿审批服务。
 *
 * <p>本服务负责保存 AI 生成的候选回复、通知主人审批，并处理主人发回的 {@code y/n/e} 命令。 它通过 {@link MessageDeliveryService} 按草稿里的
 * channel 投递消息，不直接依赖微信、Telegram 或飞书的具体客户端。
 *
 * <p>PostgreSQL 的 draft_message 是审批事实源，Redis 仅为可丢失缓存。 审批必须抢到 PENDING → SENDING
 * 才能外发；任务在外发期间保持挂起，避免失败后无法再次审批。 网络错误的发送结果不可推断，记录 SEND_UNCERTAIN，只有主人核对后才能重新开放审批。 定时补偿处理崩溃后的 SENDING
 * 和已完成草稿的任务状态同步。
 *
 * @since 0.0.1
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DraftService {

  private static final String DRAFT_KEY_PREFIX = "draft:";
  private static final String DEFAULT_CHANNEL = "WECHAT";

  private static final String STATUS_PENDING = "PENDING";
  private static final String STATUS_SENT = "SENT";
  private static final String STATUS_EDITED_AND_SENT = "EDITED_AND_SENT";
  private static final String STATUS_REJECTED = "REJECTED";
  private static final String STATUS_EXPIRED = "EXPIRED";

  /** 已抢占且即将或正在发送，不能被另一条审批命令领取。 */
  private static final String STATUS_SENDING = "SENDING";

  /** 网关结果未知，禁止自动重发。 */
  private static final String STATUS_SEND_UNCERTAIN = "SEND_UNCERTAIN";

  private final StringRedisTemplate redisTemplate;
  private final PersonaProperties properties;

  @SuppressWarnings("unused")
  private final ProceduralMemoryService proceduralMemoryService;

  private final TaskSnapshotStore taskSnapshotStore;
  private final MessageDeliveryService messageDeliveryService;
  private final OwnerIdentityService ownerIdentityService;
  private final TaskEventStore taskEventStore;
  private final DraftMessageMapper draftMessageMapper;
  private final com.personaos.social.SocialWriteStore writeStore;
  private final DraftNotificationDelivery notifications;

  /** 生产运行时使用的草稿创建入口。模型结果已生成；此处只提交带业务键的草稿和通知 outbox。 重跑返回先前的草稿，通知服务的原子领取防止并发通知；发送结果未知必须核对。 */
  public String saveDraft(
      com.personaos.agent.TaskRunContext context,
      com.personaos.model.IncomingMessage message,
      String text,
      String route) {
    LocalDateTime now = LocalDateTime.now();
    DraftMessage candidate =
        DraftMessage.builder()
            .draftId(UUID.randomUUID().toString().replace("-", ""))
            .channel(normalizeChannel(message.getChannel()))
            .toId(message.isGroup() ? message.getGroupId() : message.getFromId())
            .toName(message.getFromName())
            .originalContent(message.getContent())
            .draftContent(text)
            .executionPath(route)
            .status(STATUS_PENDING)
            .createdAt(now)
            .expiresAt(now.plusMinutes(properties.getDraft().getTimeoutMinutes()))
            .build();
    DraftMessage saved = writeStore.saveDraft(context, candidate);
    cacheDraft(saved);
    notifications.deliver(saved.getDraftId());
    return saved.getDraftId();
  }

  private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

  /**
   * 保存默认微信通道草稿并通知主人审批。
   *
   * @param toId 回复目标 ID
   * @param toName 回复目标展示名
   * @param originalContent 用户原始消息
   * @param draftContent AI 生成草稿
   * @return 草稿 ID
   */
  public String saveDraftAndNotify(
      String toId, String toName, String originalContent, String draftContent) {
    return saveDraftAndNotify(null, toId, toName, originalContent, draftContent, null);
  }

  /**
   * 保存默认微信通道草稿并绑定任务 ID。
   *
   * @param taskId 关联任务 ID
   * @param toId 回复目标 ID
   * @param toName 回复目标展示名
   * @param originalContent 用户原始消息
   * @param draftContent AI 生成草稿
   * @param executionPath AI 路由或执行路径
   * @return 草稿 ID
   */
  public String saveDraftAndNotify(
      String taskId,
      String toId,
      String toName,
      String originalContent,
      String draftContent,
      String executionPath) {
    return saveDraftAndNotify(
        DEFAULT_CHANNEL, taskId, toId, toName, originalContent, draftContent, executionPath);
  }

  /**
   * 保存指定通道草稿并通知主人审批。
   *
   * @param channel 草稿最终发送通道
   * @param taskId 关联任务 ID
   * @param toId 回复目标 ID
   * @param toName 回复目标展示名
   * @param originalContent 用户原始消息
   * @param draftContent AI 生成草稿
   * @param executionPath AI 路由或执行路径
   * @return 草稿 ID
   */
  public String saveDraftAndNotify(
      String channel,
      String taskId,
      String toId,
      String toName,
      String originalContent,
      String draftContent,
      String executionPath) {
    String draftId = UUID.randomUUID().toString().replace("-", "");
    int timeoutMinutes = properties.getDraft().getTimeoutMinutes();
    LocalDateTime createdAt = LocalDateTime.now();
    DraftMessage draft =
        DraftMessage.builder()
            .taskId(taskId)
            .channel(normalizeChannel(channel))
            .draftId(draftId)
            .toId(toId)
            .toName(toName)
            .originalContent(originalContent)
            .draftContent(draftContent)
            .executionPath(executionPath)
            .status(STATUS_PENDING)
            .createdAt(createdAt)
            .expiresAt(createdAt.plusMinutes(timeoutMinutes))
            .build();

    draftMessageMapper.insert(draft);
    cacheDraft(draft);
    appendDraftEvent(
        draft,
        "draft_created",
        Map.of(
            "channel", draft.getChannel(),
            "toId", safe(draft.getToId()),
            "expiresAt", safeTime(draft.getExpiresAt()),
            "executionPath", safe(draft.getExecutionPath())));
    notifyOwner(draft);
    log.info("[draft] saved draft={} task={} channel={}", draftId, taskId, draft.getChannel());
    return draftId;
  }

  /**
   * 处理主人审批命令。
   *
   * <p>入口必须先认证渠道来源；本方法再验证 channel/fromId 是否为配置的主人。 r 表示主人已核实未发送，仅重新开放审批；s 表示已核实发送，直接补记完成。 两者只允许处理
   * SEND_UNCERTAIN，不能覆盖正在执行的发送。
   *
   * @param channel 已认证入站渠道
   * @param fromId 该渠道的发送者标识
   * @param command 主人输入的命令，例如 {@code y abc123}、{@code n abc123} 或 {@code e abc123 新内容}
   * @return 给主人的处理结果说明
   * @throws SecurityException 发送者不是该渠道主人
   */
  public String handleOwnerCommand(String channel, String fromId, String command) {
    if (!ownerIdentityService.isOwner(
        IncomingMessage.builder().channel(channel).fromId(fromId).build())) {
      throw new SecurityException("Only the authenticated channel owner may decide a draft");
    }
    return executeDecision(command, null, null, fromId);
  }

  /** 管理令牌认证由 Controller 完成，版本及发送尝试仍在服务/SQL 层校验。 */
  public String handleAdminDecision(
      String id, long version, String decision, String content, String attempt) {
    String action =
        switch (decision) {
          case "APPROVED" -> "y";
          case "EDITED_AND_APPROVED" -> "e";
          case "REJECTED" -> "n";
          case "CONFIRMED_SENT" -> "s";
          case "CONFIRMED_NOT_SENT" -> "r";
          default -> throw com.personaos.infra.ApiProblemException.invalid("草稿审核结论无效");
        };
    if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}"))
      throw com.personaos.infra.ApiProblemException.invalid("草稿 ID 无效");
    return executeDecision(
        action + " " + id + (content == null ? "" : " " + content), version, attempt, "ADMIN");
  }

  private String executeDecision(
      String command, Long expectedVersion, String attempt, String fromId) {
    if (!StringUtils.hasText(command)) {
      return null;
    }

    String[] parts = command.trim().split("\\s+", 3);
    if (parts.length < 2) {
      return "command format: y [id], n [id], e [id] [content]";
    }

    String action = parts[0].toLowerCase();
    String draftId = parts[1];
    DraftMessage draft = getDraft(draftId);
    if (draft == null) {
      return "draft not found or expired: " + draftId;
    }
    if (expectedVersion != null) {
      String expectedTerminal =
          "n".equals(action)
              ? STATUS_REJECTED
              : "e".equals(action) ? STATUS_EDITED_AND_SENT : STATUS_SENT;
      if (expectedTerminal.equals(draft.getStatus()) && !"r".equals(action))
        return "draft already handled";
      if (!expectedVersion.equals(draft.getVersion()))
        throw com.personaos.infra.ApiProblemException.conflict("草稿版本已改变");
      if (!Set.of(STATUS_PENDING, STATUS_SEND_UNCERTAIN).contains(draft.getStatus()))
        throw com.personaos.infra.ApiProblemException.conflict("草稿状态不允许此操作");
    }
    if ("SEND_UNCERTAIN".equals(draft.getStatus())) {
      if (!Set.of("r", "s").contains(action)) {
        return "发送结果待核对：确认未发送后用 r " + draftId + " 重新开放审批；确认已发送用 s " + draftId;
      }
      String target = "s".equals(action) ? STATUS_SENT : STATUS_PENDING;
      int changed =
          expectedVersion != null
              ? draftMessageMapper.reconcileAttempt(
                  draftId,
                  target,
                  expectedVersion,
                  attempt,
                  LocalDateTime.now().plusMinutes(properties.getDraft().getTimeoutMinutes()))
              : STATUS_SENT.equals(target)
                  ? draftMessageMapper.transition(
                      draftId, "SEND_UNCERTAIN", target, LocalDateTime.now())
                  : draftMessageMapper.reopenUnsent(
                      draftId,
                      LocalDateTime.now().plusMinutes(properties.getDraft().getTimeoutMinutes()));
      if (changed == 0) {
        if (expectedVersion != null)
          throw com.personaos.infra.ApiProblemException.conflict("发送尝试或草稿状态已改变");
        return "draft already handled";
      }
      if (STATUS_SENT.equals(target)) {
        markTaskDone(draft);
      }
      draft.setStatus(target);
      appendDraftEvent(
          draft, "draft_send_reconciled", Map.of("resolution", target, "fromId", fromId));
      return STATUS_SENT.equals(target) ? "已确认发送" : "已重新开放审批，请再次确认发送";
    }
    if (!STATUS_PENDING.equals(draft.getStatus())) {
      if (STATUS_SENDING.equals(draft.getStatus())) {
        return "发送处理中；若进程已中断，请等待对账标记结果待核对后使用 r/s 命令";
      }
      return "draft already handled";
    }
    if (expireIfExpired(draft, LocalDateTime.now())) {
      return "draft expired: " + draftId;
    }

    if (!Set.of("y", "n", "e").contains(action)) {
      return "unknown command: use y/n/e";
    }
    if ("e".equals(action)
        && (parts.length < 3 || parts[2].isBlank() || parts[2].length() > 8000)) {
      return "edited content must contain 1-8000 characters";
    }
    String claimedStatus = "n".equals(action) ? STATUS_REJECTED : "SENDING";
    String edited = "e".equals(action) ? parts[2] : null;
    int claimed =
        expectedVersion == null
            ? draftMessageMapper.claimPending(draftId, claimedStatus, edited, LocalDateTime.now())
            : draftMessageMapper.claimVersion(
                draftId, claimedStatus, edited, LocalDateTime.now(), expectedVersion);
    if (claimed == 0) {
      if (expectedVersion != null)
        throw com.personaos.infra.ApiProblemException.conflict("草稿已处理、过期或版本改变");
      return "draft already handled or expired";
    }
    if (edited != null) {
      draft.setDraftContent(edited);
    }
    draft.setStatus(claimedStatus);
    if ("SENDING".equals(claimedStatus)) {
      DraftMessage claimedDraft = draftMessageMapper.selectById(draftId);
      if (claimedDraft != null) draft.setSendAttempt(claimedDraft.getSendAttempt());
    }
    return switch (action) {
      case "y" -> processApprove(draft);
      case "n" -> processReject(draft);
      case "e" -> parts.length < 3 ? "missing edited content" : processEdit(draft, parts[2]);
      default -> "unknown command: use y/n/e";
    };
  }

  /**
   * 补偿已经过期但数据库任务仍等待审批的草稿。
   *
   * @return 本次补偿处理的任务数量
   */
  public int compensateExpiredDrafts() {
    List<TaskState> awaitingTasks = taskSnapshotStore.findAwaitingApprovalTasks();
    int compensated = 0;
    LocalDateTime now = LocalDateTime.now();
    for (TaskState state : awaitingTasks) {
      if (!StringUtils.hasText(state.getDraftId())) {
        continue;
      }
      DraftMessage draft = getDraft(state.getDraftId());
      boolean expired = draft == null || expireIfExpired(draft, now);
      if (!expired) {
        continue;
      }

      expireAwaitingTask(state);
      compensated++;
    }

    if (compensated > 0) {
      log.warn("[draft] compensated expired drafts count={}", compensated);
    }
    return compensated;
  }

  /**
   * 如果草稿已到期，则同步数据库状态并记录处理时间。
   *
   * <p>审批命令和补偿扫描共用这个判断，避免一个链路认为草稿仍可审批， 另一个链路又把同一草稿对应任务标记失败。
   *
   * @param draft 待检查草稿
   * @param now 当前时间
   * @return true 表示草稿已经过期并被标记为 EXPIRED
   */
  private boolean expireIfExpired(DraftMessage draft, LocalDateTime now) {
    if (draft == null || draft.getExpiresAt() == null || draft.getExpiresAt().isAfter(now)) {
      return false;
    }

    if (!STATUS_PENDING.equals(draft.getStatus())) {
      return STATUS_EXPIRED.equals(draft.getStatus());
    }
    return draftMessageMapper.transition(draft.getDraftId(), STATUS_PENDING, STATUS_EXPIRED, now)
        == 1;
  }

  /**
   * 将等待审批的任务补偿为失败。
   *
   * <p>这里不再假设 Redis 是草稿事实源。即使 Redis key 已消失，也会优先读取 PostgreSQL 中的 draft_message，并在需要时把草稿状态同步为
   * EXPIRED。
   *
   * @param state 仍停留在 AWAITING_APPROVAL 的任务快照
   */
  private void expireAwaitingTask(TaskState state) {
    String reason = "draft expired: " + state.getDraftId();
    taskSnapshotStore.transitionFrom(
        state.getTaskId(), TaskStatus.SUSPENDED, TaskStatus.FAILED, TaskStep.FAILED, reason);
    taskEventStore.append(
        state.getTaskId(),
        "draft_expired",
        Map.of(
            "draftId", state.getDraftId(),
            "previousStatus", state.getStatus().getValue(),
            "previousStep", state.getCurrentStep().getValue()),
        "SCHEDULER");
  }

  /**
   * 定时对账发送状态并处理过期草稿。
   *
   * <p>十分钟前抢占但未落终态的发送被视为结果未知，不自动重试。 已提交的终态重复同步是安全的，TaskSnapshotStore 使用条件转换保护任务。
   */
  @Scheduled(fixedDelay = 300000)
  public void compensateExpiredDraftsOnSchedule() {
    draftMessageMapper.markStaleSending(LocalDateTime.now().minusMinutes(10));
    for (DraftMessage draft : draftMessageMapper.findUnreconciled()) {
      try {
        if (Set.of(STATUS_SENT, STATUS_EDITED_AND_SENT).contains(draft.getStatus())) {
          markTaskDone(draft);
        } else {
          markTaskFailed(draft, "draft " + draft.getStatus());
        }
      } catch (Exception e) {
        log.warn("[draft] reconciliation failed draftId={}", draft.getDraftId(), e);
      }
    }
    compensateExpiredDrafts();
  }

  /** 定时输出草稿积压情况。 */
  @Scheduled(fixedDelay = 300000)
  private void reportDraftHealthOnSchedule() {
    reportHealth();
  }

  private String processApprove(DraftMessage draft) {
    OutboundMessageResult result =
        sendDraftMessage(
            draft,
            draft.getDraftContent(),
            "approve-" + safeTaskId(draft) + "-" + draft.getDraftId());
    if (result == null) {
      return "发送未完成，请检查网关；发送结果不确定时需要 r/s 核对后处理";
    }
    LocalDateTime now = LocalDateTime.now();
    draft.setApprovedAt(now);
    draft.setHandledAt(now);
    if (finishSendAttempt(draft, STATUS_SENT, now) == 0) {
      return "网关已返回成功，但草稿状态已改变，请核对发送结果";
    }
    draft.setStatus(STATUS_SENT);
    appendDraftEvent(draft, "draft_approved", sendPayload(result));
    markTaskDone(draft);
    return "sent to " + draft.getToName();
  }

  private String processReject(DraftMessage draft) {
    draft.setHandledAt(LocalDateTime.now());
    appendDraftEvent(
        draft,
        "draft_rejected",
        Map.of(
            "channel", safe(draft.getChannel()),
            "toId", safe(draft.getToId())));
    markTaskFailed(draft, "owner rejected draft");
    return "rejected draft for " + draft.getToName();
  }

  private String processEdit(DraftMessage draft, String newContent) {
    OutboundMessageResult result =
        sendDraftMessage(draft, newContent, "edit-" + safeTaskId(draft) + "-" + draft.getDraftId());
    if (result == null) {
      return "发送未完成，请检查网关；发送结果不确定时需要 r/s 核对后处理";
    }
    LocalDateTime now = LocalDateTime.now();
    draft.setDraftContent(newContent);
    draft.setApprovedAt(now);
    draft.setHandledAt(now);
    if (finishSendAttempt(draft, STATUS_EDITED_AND_SENT, now) == 0) {
      return "网关已返回成功，但草稿状态已改变，请核对发送结果";
    }
    draft.setStatus(STATUS_EDITED_AND_SENT);
    appendDraftEvent(draft, "draft_approved", sendPayload(result));
    markTaskDone(draft);
    return "sent edited message to " + draft.getToName();
  }

  private void notifyOwner(DraftMessage draft) {
    String msg =
        String.format(
            """
            Pending draft
            ID: %s
            Channel: %s
            ExpiresAt: %s
            From: %s
            Original: %s
            Reply:
            %s

            Commands:
            y %s
            n %s
            e %s [content]
            """,
            draft.getDraftId(),
            draft.getChannel(),
            safeTime(draft.getExpiresAt()),
            draft.getToName(),
            draft.getOriginalContent(),
            draft.getDraftContent(),
            draft.getDraftId(),
            draft.getDraftId(),
            draft.getDraftId());

    try {
      messageDeliveryService.send(
          ownerIdentityService.defaultChannel(),
          ownerIdentityService.ownerIdFor(ownerIdentityService.defaultChannel()),
          msg,
          "draft-notify-" + safeTaskId(draft) + "-" + draft.getDraftId());
    } catch (MessageChannelException e) {
      recordGatewayFailure(draft, e);
      log.warn(
          "[draft] owner notification failed, durable draft remains pending id={}",
          draft.getDraftId());
    }
  }

  /**
   * 发送数据（DraftMessage）。
   *
   * @param draft 参数
   * @param content 参数
   * @param requestId 参数
   * @return 返回值
   */
  private int finishSendAttempt(DraftMessage draft, String status, LocalDateTime now) {
    // Null is retained only for legacy records and isolated tests; new production claims always
    // create an attempt UUID.
    return draft.getSendAttempt() == null
        ? draftMessageMapper.transition(draft.getDraftId(), STATUS_SENDING, status, now)
        : draftMessageMapper.finishAttempt(draft.getDraftId(), draft.getSendAttempt(), status, now);
  }

  private OutboundMessageResult sendDraftMessage(
      DraftMessage draft, String content, String requestId) {
    try {
      OutboundMessageResult result =
          messageDeliveryService.send(
              normalizeChannel(draft.getChannel()), draft.getToId(), content, requestId);
      if (result == null || !result.success()) {
        throw new MessageChannelException(
            draft.getChannel(),
            requestId,
            result == null ? 0 : result.statusCode(),
            false,
            "channel returned unsuccessful result");
      }
      return result;
    } catch (MessageChannelException e) {
      // 明确的 4xx 拒绝可以再次审批；网络错误/5xx 无法证明未发送，必须人工核对。
      String status =
          e.statusCode() >= 400 && e.statusCode() < 500 && e.statusCode() != 408
              ? STATUS_PENDING
              : STATUS_SEND_UNCERTAIN;
      finishSendAttempt(draft, status, LocalDateTime.now());
      draft.setStatus(status);
      recordGatewayFailure(draft, e);
      return null;
    }
  }

  private DraftMessage getDraft(String draftId) {
    return draftMessageMapper.selectById(draftId);
  }

  private void cacheDraft(DraftMessage draft) {
    try {
      redisTemplate
          .opsForValue()
          .set(
              draftKey(draft.getDraftId()),
              objectMapper.writeValueAsString(draft),
              properties.getDraft().getTimeoutMinutes(),
              TimeUnit.MINUTES);
    } catch (Exception e) {
      log.error("[draft] redis cache update failed draftId={}", draft.getDraftId(), e);
    }
  }

  private void markTaskDone(DraftMessage draft) {
    if (!StringUtils.hasText(draft.getTaskId())) {
      return;
    }
    taskSnapshotStore.transitionFrom(
        draft.getTaskId(), TaskStatus.SUSPENDED, TaskStatus.RESUMED, TaskStep.SENDING, null);
    taskSnapshotStore.transitionFrom(
        draft.getTaskId(), TaskStatus.RESUMED, TaskStatus.DONE, TaskStep.COMPLETED, null);
  }

  private void markTaskFailed(DraftMessage draft, String reason) {
    if (!StringUtils.hasText(draft.getTaskId())) {
      return;
    }
    taskSnapshotStore.transitionFrom(
        draft.getTaskId(), TaskStatus.SUSPENDED, TaskStatus.FAILED, TaskStep.FAILED, reason);
  }

  /** 输出当前待审草稿数量。 */
  public void reportHealth() {
    Long pending =
        draftMessageMapper.selectCount(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<DraftMessage>()
                .eq(DraftMessage::getStatus, STATUS_PENDING));
    log.info("[draft] pending draft count={}", pending);
  }

  private void appendDraftEvent(DraftMessage draft, String kind, Map<String, Object> payload) {
    if (!StringUtils.hasText(draft.getTaskId())) {
      return;
    }
    taskEventStore.append(draft.getTaskId(), kind, withDraftPayload(draft, payload), "OWNER");
  }

  /**
   * 记录审计或状态（GatewayFailure）。
   *
   * @param draft 参数
   * @param exception 参数
   */
  private void recordGatewayFailure(DraftMessage draft, MessageChannelException exception) {
    if (!StringUtils.hasText(draft.getTaskId())) {
      return;
    }
    taskEventStore.append(
        draft.getTaskId(),
        "gateway_send_failed",
        withDraftPayload(
            draft,
            Map.of(
                "channel", safe(exception.channel()),
                "requestId", safe(exception.requestId()),
                "statusCode", exception.statusCode(),
                "retryable", exception.retryable(),
                "message", safe(exception.getMessage()))),
        "SYSTEM");
  }

  /**
   * 发送数据（Payload）。
   *
   * @param result 参数
   * @return 返回值
   */
  private Map<String, Object> sendPayload(OutboundMessageResult result) {
    if (result == null) {
      return Map.of();
    }
    return Map.of(
        "channel", safe(result.channel()),
        "requestId", safe(result.requestId()),
        "statusCode", result.statusCode(),
        "attempts", result.attempts(),
        "message", safe(result.message()));
  }

  private Map<String, Object> withDraftPayload(DraftMessage draft, Map<String, Object> payload) {
    java.util.LinkedHashMap<String, Object> result = new java.util.LinkedHashMap<>();
    result.put("draftId", safe(draft.getDraftId()));
    result.put("draftStatus", safe(draft.getStatus()));
    result.put("channel", safe(draft.getChannel()));
    result.put("toId", safe(draft.getToId()));
    result.putAll(payload);
    return result;
  }

  /**
   * 规范化输入值（Channel）。
   *
   * @param channel 参数
   * @return 返回值
   */
  private String normalizeChannel(String channel) {
    return StringUtils.hasText(channel) ? channel.trim().toUpperCase() : DEFAULT_CHANNEL;
  }

  /**
   * 草稿相关（Key）。
   *
   * @param draftId 参数
   * @return 返回值
   */
  private String draftKey(String draftId) {
    return DRAFT_KEY_PREFIX + draftId;
  }

  private String safeTaskId(DraftMessage draft) {
    return StringUtils.hasText(draft.getTaskId()) ? draft.getTaskId() : "no-task";
  }

  private String safe(String value) {
    return value == null ? "" : value;
  }

  private String safeTime(LocalDateTime value) {
    return value == null ? "" : value.toString();
  }
}
