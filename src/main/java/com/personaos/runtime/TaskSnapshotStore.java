package com.personaos.runtime;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 任务快照持久化服务。
 *
 * <p>Redis 现在只负责队列调度；任务状态和状态历史统一写入 PostgreSQL。 这样做参考了 Temporal、JobRunr、DBOS 这类持久化任务系统的共性：
 * “可恢复的任务状态”必须在可靠存储中，而不是只存在内存或临时队列里。
 *
 * <p>这是任务状态机的唯一写入口。调用方必须通过本服务修改状态， 由 {@link TaskTransitionPolicy} 统一校验状态流转是否合法。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskSnapshotStore {

  private static final String DEFAULT_OPERATOR = "SYSTEM";

  private final TaskStateMapper taskStateMapper;
  private final TaskStateTransitionMapper transitionMapper;
  private final TaskEventStore taskEventStore;

  /** 业务审核在同一事务中先锁任务行，再锁所属记录；本方法本身不改变任务状态。 */
  @Transactional(propagation = Propagation.MANDATORY)
  public TaskState lockForBusiness(String taskId) {
    return taskStateMapper.lockForClaimCheck(taskId);
  }

  /**
   * 为同一事务内的业务步骤写入校验并锁定当前租约。
   *
   * <p>必须先取得行锁再检查时间，防止等待锁期间租约过期。锁只覆盖数据库写入， 不得跨越 AI 或外部工具调用；事务提交前回收器和新 Worker 无法更换持有者。
   *
   * @param taskId 当前任务 ID
   * @param owner 本次领取的唯一标识
   * @throws IllegalStateException 租约缺失、过期或已被替换
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void requireActiveClaim(String taskId, String owner) {
    if (!StringUtils.hasText(taskId) || !StringUtils.hasText(owner)) {
      throw new IllegalStateException("active task lease is required");
    }
    TaskState state = taskStateMapper.lockForClaimCheck(taskId);
    if (state == null
        || state.getStatus() != TaskStatus.RUNNING
        || !owner.equals(state.getClaimedBy())
        || state.getLeaseExpiresAt() == null
        || !state.getLeaseExpiresAt().isAfter(LocalDateTime.now())) {
      throw new IllegalStateException("task lease lost: " + taskId);
    }
  }

  /**
   * 原子提交本次领取的结果，失效执行者不能覆盖新执行者的任务状态。
   *
   * @param taskId 任务 ID
   * @param owner 每次领取生成的唯一标识，与 claimed_by 一致
   * @param status 目标状态，重试使用 READY
   * @param step 目标步骤
   * @param reason 结果或失败原因
   * @param draftId 审批草稿 ID，null 保留已有值
   * @param retryCount 新重试次数，null 保留已有值
   * @return 成功提交为 true，租约失效或状态已改变为 false
   */
  @Transactional
  public boolean finishClaim(
      String taskId,
      String owner,
      TaskStatus status,
      TaskStep step,
      String reason,
      String draftId,
      Integer retryCount) {
    if (!StringUtils.hasText(owner)) {
      throw new IllegalArgumentException("lease owner is required");
    }
    TaskTransitionPolicy.assertAllowed(taskId, TaskStatus.RUNNING, status);
    if (taskStateMapper.finishClaim(
            taskId,
            owner,
            status.getValue(),
            step.getValue(),
            reason,
            draftId,
            retryCount,
            LocalDateTime.now())
        != 1) {
      return false;
    }
    recordTransition(taskId, TaskStatus.RUNNING, status, step, reason, owner);
    recordEvent(load(taskId), TaskStatus.RUNNING);
    return true;
  }

  /**
   * 在数据库中比较预期状态并推进审批结果，重复或过时回调不覆盖当前任务。
   *
   * @param taskId 任务 ID
   * @param expected 预期的当前状态
   * @param target 目标状态
   * @param step 目标步骤
   * @param reason 状态变化原因
   * @return 条件转换成功为 true，否则为 false
   */
  @Transactional
  public boolean transitionFrom(
      String taskId, TaskStatus expected, TaskStatus target, TaskStep step, String reason) {
    TaskTransitionPolicy.assertAllowed(taskId, expected, target);
    if (taskStateMapper.transitionFrom(
            taskId,
            expected.getValue(),
            target.getValue(),
            step.getValue(),
            reason,
            LocalDateTime.now())
        != 1) {
      return false;
    }
    recordTransition(taskId, expected, target, step, reason, DEFAULT_OPERATOR);
    recordEvent(load(taskId), expected);
    return true;
  }

  /**
   * 将已完成审批的挂起任务交回 Dispatcher，两个状态转换处于同一事务。
   *
   * @param taskId 已解决所有审批等待点的任务 ID
   * @return 从 SUSPENDED 恢复成功为 true，任务尚在执行或已被恢复为 false
   */
  @Transactional
  public boolean resumeForDispatch(String taskId) {
    if (!transitionFrom(
        taskId, TaskStatus.SUSPENDED, TaskStatus.RESUMED, TaskStep.READY, "approval resolved")) {
      return false;
    }
    if (!transitionFrom(
        taskId, TaskStatus.RESUMED, TaskStatus.READY, TaskStep.READY, "approval resolved")) {
      throw new IllegalStateException("approval resume lost task state: " + taskId);
    }
    return true;
  }

  /**
   * 保存完整任务快照。
   *
   * <p>首次保存只允许进入 QUEUED。更新已有快照时，会根据数据库中的旧状态 校验新状态是否允许，并记录一条状态流转日志。
   *
   * @param state 任务快照
   */
  @Transactional
  public void save(TaskState state) {
    validateState(state);

    TaskState existing = load(state.getTaskId());
    TaskStatus fromStatus = existing == null ? null : existing.getStatus();
    LocalDateTime existingCreatedAt = existing == null ? null : existing.getCreatedAt();

    persist(state, fromStatus, existingCreatedAt, existing != null);
  }

  /**
   * 读取任务最新快照。
   *
   * @param taskId 任务 ID
   * @return 任务快照；taskId 为空或数据库不存在时返回 null
   */
  public TaskState load(String taskId) {
    if (!StringUtils.hasText(taskId)) {
      return null;
    }
    return taskStateMapper.selectById(taskId);
  }

  /**
   * 从快照存储查询最近任务。
   *
   * @param status 状态过滤，可为空
   * @param taskType 任务类型过滤，可为空
   * @param limit 条数上限
   * @return 任务状态列表
   */
  public List<TaskState> listRecent(TaskStatus status, String taskType, int limit) {
    LambdaQueryWrapper<TaskState> wrapper =
        new LambdaQueryWrapper<TaskState>()
            .orderByDesc(TaskState::getUpdatedAt)
            .orderByDesc(TaskState::getCreatedAt)
            .last("LIMIT " + Math.max(1, Math.min(limit, 200)));
    if (status != null) {
      wrapper.eq(TaskState::getStatus, status);
    }
    if (StringUtils.hasText(taskType)) {
      wrapper.eq(TaskState::getTaskType, taskType.trim().toUpperCase());
    }
    return taskStateMapper.selectList(wrapper);
  }

  /**
   * 查询仍停留在主人审批点的任务。
   *
   * <p>草稿和过期时间以 PostgreSQL 为准；补偿任务通过 draftId 关联持久化草稿， Redis 缓存是否存在不参与过期判断。
   *
   * @return 等待草稿审批的任务快照列表
   */
  public List<TaskState> findAwaitingApprovalTasks() {
    return taskStateMapper.selectList(
        new LambdaQueryWrapper<TaskState>()
            .eq(TaskState::getStatus, TaskStatus.SUSPENDED)
            .eq(TaskState::getCurrentStep, TaskStep.AWAITING_APPROVAL)
            .isNotNull(TaskState::getDraftId));
  }

  /**
   * 原子领取任务（READY -> RUNNING）。
   *
   * <p>这是让运行时可恢复的核心原语：Worker 的 Redis 快路和 Dispatcher 的 DB 扫描路 都通过本方法领取任务。底层是一条带 WHERE 条件的
   * UPDATE，数据库行级锁保证并发下 同一任务只会被领取一次，杜绝双执行。领取成功后补记一条状态流转和事件，保持审计完整。
   *
   * @param taskId 任务 ID
   * @param worker 领取者标识
   * @param leaseDuration 本次租约时长
   * @return 领取成功返回领取后的快照；任务已被他人领取或不可领取时返回空
   */
  @Transactional
  public Optional<TaskState> tryClaim(String taskId, String worker, Duration leaseDuration) {
    LocalDateTime now = LocalDateTime.now();
    LocalDateTime leaseExpiresAt = now.plus(leaseDuration);
    int updated = taskStateMapper.claim(taskId, worker, leaseExpiresAt, now);
    if (updated != 1) {
      return Optional.empty();
    }
    TaskState claimed = load(taskId);
    recordTransition(
        taskId,
        TaskStatus.READY,
        TaskStatus.RUNNING,
        TaskStep.RUNNING,
        "claimed by " + worker,
        worker);
    recordEvent(claimed, TaskStatus.READY);
    return Optional.of(claimed);
  }

  /**
   * 刷新 RUNNING 任务租约。
   *
   * <p>长任务可能运行数分钟甚至更久。如果只在领取时写一次 {@code lease_expires_at}， Dispatcher
   * 会在任务仍然正常执行时把它当成过期任务回收，导致同一个任务被重复执行。 本方法只更新租约字段和心跳时间，不记录状态流转，因为生命周期状态没有变化。
   *
   * @param taskId 任务 ID
   * @param worker 当前持有租约的执行者标识，必须与 {@code claimed_by} 一致
   * @param leaseDuration 新租约时长
   * @return true 表示续租成功；false 表示任务已不再由该 worker 持有或旧租约已过期
   */
  public boolean renewLease(String taskId, String worker, Duration leaseDuration) {
    if (!StringUtils.hasText(taskId)) {
      throw new IllegalArgumentException("taskId 不能为空");
    }
    if (!StringUtils.hasText(worker)) {
      throw new IllegalArgumentException("worker 不能为空");
    }
    Duration safeLease =
        leaseDuration == null || leaseDuration.isNegative() || leaseDuration.isZero()
            ? Duration.ofSeconds(1)
            : leaseDuration;
    LocalDateTime now = LocalDateTime.now();
    int updated = taskStateMapper.renewLease(taskId, worker, now.plus(safeLease), now);
    if (updated == 0) {
      log.warn("[worker] lease heartbeat ignored taskId={} worker={}", taskId, worker);
      return false;
    }
    return true;
  }

  /**
   * 扫描可领取任务（READY、已到计划时间、无有效租约）。
   *
   * @param limit 返回条数上限
   * @return 候选任务快照
   */
  public List<TaskState> findClaimable(int limit) {
    int safeLimit = Math.max(1, Math.min(limit, 200));
    return taskStateMapper.findClaimable(LocalDateTime.now(), safeLimit);
  }

  /**
   * 回收租约已过期的 RUNNING 任务，使其重新变回 READY 等待重新调度。
   *
   * <p>用于进程崩溃或任务卡死后的恢复：执行者死亡后租约不再续期，过期即被回收。 每次回收都补记 RUNNING -> READY 的状态流转和事件，便于复盘"哪些任务因超时被重投"。
   *
   * @param limit 单轮回收上限
   * @return 实际回收的任务数
   */
  @Transactional
  public int reclaimExpiredLeases(int limit) {
    LocalDateTime now = LocalDateTime.now();
    int safeLimit = Math.max(1, Math.min(limit, 200));
    List<TaskState> expired = taskStateMapper.findExpiredRunning(now, safeLimit);
    int reclaimed = 0;
    for (TaskState stale : expired) {
      int updated = taskStateMapper.reclaim(stale.getTaskId(), now);
      if (updated == 1) {
        TaskState fresh = load(stale.getTaskId());
        recordTransition(
            stale.getTaskId(),
            TaskStatus.RUNNING,
            TaskStatus.READY,
            TaskStep.READY,
            "lease expired, reclaimed",
            DEFAULT_OPERATOR);
        recordEvent(fresh, TaskStatus.RUNNING);
        reclaimed++;
      }
    }
    if (reclaimed > 0) {
      log.warn("[dispatcher] reclaimed {} expired task lease(s)", reclaimed);
    }
    return reclaimed;
  }

  /**
   * 更新任务状态。
   *
   * @param taskId 任务 ID
   * @param status 目标生命周期状态
   * @param currentStep 目标业务步骤
   * @param errorMessage 错误或说明信息
   */
  @Transactional
  public void updateStatus(
      String taskId, TaskStatus status, TaskStep currentStep, String errorMessage) {
    updateStatus(taskId, status, currentStep, errorMessage, null);
  }

  /**
   * 失败重投前的原子记账：一个事务内同步重试次数并把任务置回 READY。
   *
   * <p>顺序约定是"DB 先行、Redis 仅作唤醒信号"：调用方必须先调本方法落库成功， 再向 Redis 推重试消息；Redis 推送失败可以忽略——任务已是 READY，
   * Dispatcher 的 DB 扫描会兜底捞起。
   *
   * @param taskId 任务 ID
   * @param retryCount 最新重试次数
   * @param reason 重投原因
   */
  @Transactional
  public void prepareRetry(String taskId, int retryCount, String reason) {
    TaskState state = load(taskId);
    if (state == null) {
      throw new IllegalStateException("任务快照不存在，无法重投：" + taskId);
    }
    state.setRetryCount(Math.max(0, retryCount));

    TaskStatus fromStatus = state.getStatus();
    LocalDateTime existingCreatedAt = state.getCreatedAt();
    state.setStatus(TaskStatus.READY);
    state.setCurrentStep(TaskStep.RETRY_QUEUED);
    state.setErrorMessage(reason);
    persist(state, fromStatus, existingCreatedAt, true);
  }

  /**
   * 同步任务重试次数。
   *
   * <p>Redis 中的 {@link TaskMessage#retryCount} 不是可靠事实源。任务失败重投后必须把最新 retryCount 同步到 task_snapshot，否则
   * Dispatcher 从 PostgreSQL 恢复 READY 任务时会把 重试次数重建为 0，导致失败任务获得额外重试预算。
   *
   * @param taskId 任务 ID
   * @param retryCount 最新重试次数
   */
  public void updateRetryCount(String taskId, int retryCount) {
    TaskState state = load(taskId);
    if (state == null) {
      throw new IllegalStateException("任务快照不存在，无法更新重试次数：" + taskId);
    }
    state.setRetryCount(Math.max(0, retryCount));
    state.setUpdatedAt(LocalDateTime.now());
    taskStateMapper.updateById(state);
  }

  /**
   * 将任务标记为可执行。
   *
   * <p>任务创建后先进入 {@link TaskStatus#QUEUED}，只有依赖、计划时间和基础校验满足后， 才能通过本方法进入 {@link
   * TaskStatus#READY}。任务提交由 {@link TaskSubmissionStore} 在接收事务中晋升， Dispatcher 从已提交的 READY 快照恢复调度，不依赖
   * Redis 信号存在。
   *
   * @param taskId 任务 ID
   * @param reason 晋升原因
   */
  @Transactional
  public void markReady(String taskId, String reason) {
    updateStatus(taskId, TaskStatus.READY, TaskStep.READY, reason);
  }

  /**
   * 将任务标记为可恢复阻塞。
   *
   * <p>BLOCKED 表示任务暂时不能继续，但还不应该进入最终失败。 典型场景包括缺少主人补充信息、外部系统不可用、后续熔断或人工排查。
   *
   * @param taskId 任务 ID
   * @param reason 阻塞原因
   */
  @Transactional
  public void markBlocked(String taskId, String reason) {
    updateStatus(taskId, TaskStatus.BLOCKED, TaskStep.BLOCKED, reason);
  }

  /**
   * 归档任务。
   *
   * <p>归档只表示任务不再出现在活跃任务板中，不删除 task_snapshot 和 task_state_transition 中的审计数据。
   *
   * @param taskId 任务 ID
   * @param reason 归档原因
   */
  @Transactional
  public void archive(String taskId, String reason) {
    updateStatus(taskId, TaskStatus.ARCHIVED, TaskStep.ARCHIVED, reason);
  }

  /**
   * 更新任务状态。
   *
   * <p>draftId 只在进入 AWAITING_APPROVAL 等需要恢复审批现场的状态时写入。 如果传入 null，会保留数据库中已有的 draftId。
   *
   * @param taskId 任务 ID
   * @param status 目标生命周期状态
   * @param currentStep 目标业务步骤
   * @param errorMessage 错误或说明信息
   * @param draftId 审批草稿 ID，可为空
   */
  @Transactional
  public void updateStatus(
      String taskId, TaskStatus status, TaskStep currentStep, String errorMessage, String draftId) {
    TaskState state = load(taskId);
    if (state == null) {
      throw new IllegalStateException("任务快照不存在，无法更新状态：" + taskId);
    }

    TaskStatus fromStatus = state.getStatus();
    LocalDateTime existingCreatedAt = state.getCreatedAt();

    state.setStatus(status);
    state.setCurrentStep(currentStep);
    state.setErrorMessage(errorMessage);
    if (StringUtils.hasText(draftId)) {
      state.setDraftId(draftId);
    }

    persist(state, fromStatus, existingCreatedAt, true);
  }

  /**
   * 持久化快照并追加状态流转日志。
   *
   * <p>这是状态写入的核心路径：先校验白名单，再更新或插入快照， 最后记录 task_state_transition。不要绕过本方法直接操作 mapper。
   *
   * @param state 待保存的任务快照
   * @param fromStatus 旧状态，首次创建时为 null
   * @param existingCreatedAt 数据库中已有创建时间
   * @param updateExisting true 表示更新已有快照，false 表示首次插入
   */
  private void persist(
      TaskState state,
      TaskStatus fromStatus,
      LocalDateTime existingCreatedAt,
      boolean updateExisting) {
    TaskTransitionPolicy.assertAllowed(state.getTaskId(), fromStatus, state.getStatus());

    LocalDateTime now = LocalDateTime.now();
    if (state.getCreatedAt() == null) {
      state.setCreatedAt(existingCreatedAt == null ? now : existingCreatedAt);
    }
    state.setUpdatedAt(now);

    if (updateExisting) {
      taskStateMapper.updateById(state);
    } else {
      taskStateMapper.insert(state);
    }

    recordTransition(
        state.getTaskId(),
        fromStatus,
        state.getStatus(),
        state.getCurrentStep(),
        state.getErrorMessage(),
        DEFAULT_OPERATOR);
    recordEvent(state, fromStatus);
  }

  /**
   * 校验任务快照是否具备最小必填字段。
   *
   * @param state 待校验的任务快照
   */
  private void validateState(TaskState state) {
    if (state == null) {
      throw new IllegalArgumentException("任务快照不能为空");
    }
    if (!StringUtils.hasText(state.getTaskId())) {
      throw new IllegalArgumentException("taskId 不能为空");
    }
    if (state.getStatus() == null) {
      throw new IllegalArgumentException("任务状态不能为空：" + state.getTaskId());
    }
    if (state.getCurrentStep() == null) {
      throw new IllegalArgumentException("任务步骤不能为空：" + state.getTaskId());
    }
  }

  /**
   * 记录一条状态流转日志。
   *
   * @param taskId 任务 ID
   * @param fromStatus 流转前状态
   * @param toStatus 流转后状态
   * @param toStep 流转后的业务步骤
   * @param reason 流转原因
   * @param operator 操作者标识
   */
  private void recordTransition(
      String taskId,
      TaskStatus fromStatus,
      TaskStatus toStatus,
      TaskStep toStep,
      String reason,
      String operator) {
    transitionMapper.insert(
        TaskStateTransition.builder()
            .taskId(taskId)
            .fromStatus(fromStatus)
            .toStatus(toStatus)
            .toStep(toStep)
            .reason(reason)
            .operator(operator)
            .createdAt(LocalDateTime.now())
            .build());
  }

  /**
   * 为状态流转追加一条结构化任务事件。
   *
   * <p>状态机仍以 task_snapshot 和 task_state_transition 为准；task_event 是给控制台、
   * 审计和复盘使用的事实流，因此写入失败必须回滚本次状态提交。
   *
   * @param state 已持久化的新任务快照
   * @param fromStatus 流转前状态
   */
  private void recordEvent(TaskState state, TaskStatus fromStatus) {
    try {
      taskEventStore.append(
          state.getTaskId(),
          eventKindFor(state.getStatus()),
          Map.of(
              "fromStatus", fromStatus == null ? "" : fromStatus.getValue(),
              "toStatus", state.getStatus().getValue(),
              "toStep", state.getCurrentStep().getValue(),
              "reason", state.getErrorMessage() == null ? "" : state.getErrorMessage(),
              "draftId", state.getDraftId() == null ? "" : state.getDraftId()),
          DEFAULT_OPERATOR);
    } catch (Exception e) {
      throw new IllegalStateException("task state audit failed: " + state.getTaskId(), e);
    }
  }

  /**
   * 把生命周期状态转换成事件类型。
   *
   * @param status 任务状态
   * @return 事件类型
   */
  private String eventKindFor(TaskStatus status) {
    return switch (status) {
      case QUEUED -> "task_created";
      case READY -> "task_ready";
      case RUNNING -> "task_running";
      case SUSPENDED -> "task_suspended";
      case RESUMED -> "task_resumed";
      case BLOCKED -> "task_blocked";
      case DONE -> "task_done";
      case FAILED -> "task_failed";
      case ARCHIVED -> "task_archived";
    };
  }
}
