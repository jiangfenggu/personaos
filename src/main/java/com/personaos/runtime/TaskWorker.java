package com.personaos.runtime;

import com.personaos.agent.AgentRunResult;
import com.personaos.agent.AgentWorker;
import com.personaos.agent.TaskRunContext;
import com.personaos.config.RuntimeProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 后台任务消费者。
 *
 * <p>Worker 负责从 Redis 快路领取任务、执行 Agent、记录运行结果并推动任务状态流转。 具体业务处理必须放在 {@link AgentWorker}
 * 实现中，运行时层只保留调度、执行和状态落库职责。
 */
@Slf4j
@Service
public class TaskWorker {

  private static final String WORKER_NAME = "worker";

  private final TaskQueue queue;
  private final List<AgentWorker> agentWorkers;
  private final TaskSnapshotStore taskSnapshotStore;
  private final TaskRunStore taskRunStore;
  private final RuntimeProperties runtimeProperties;

  private ExecutorService executor;
  private final ScheduledExecutorService heartbeatExecutor;
  private Thread pollingThread;
  private TaskResultCommitter resultCommitter;

  /** Spring 使用完整提交器；旧构造器仅保留给既有隔离单元测试。 */
  @org.springframework.beans.factory.annotation.Autowired
  public TaskWorker(
      TaskQueue queue,
      List<AgentWorker> workers,
      TaskSnapshotStore snapshots,
      TaskRunStore runs,
      RuntimeProperties properties,
      TaskResultCommitter committer) {
    this(queue, workers, snapshots, runs, properties);
    this.resultCommitter = committer;
  }

  /** 构造任务工作者，绑定队列与执行依赖。 */
  public TaskWorker(
      TaskQueue queue,
      List<AgentWorker> agentWorkers,
      TaskSnapshotStore taskSnapshotStore,
      TaskRunStore taskRunStore,
      RuntimeProperties runtimeProperties) {
    this.queue = queue;
    this.agentWorkers = agentWorkers;
    this.taskSnapshotStore = taskSnapshotStore;
    this.taskRunStore = taskRunStore;
    this.runtimeProperties = runtimeProperties;
    this.heartbeatExecutor =
        Executors.newSingleThreadScheduledExecutor(
            runnable -> {
              Thread thread = new Thread(runnable);
              thread.setName("task-lease-heartbeat");
              thread.setDaemon(true);
              return thread;
            });
  }

  TaskWorker(
      TaskQueue queue,
      List<AgentWorker> agentWorkers,
      TaskSnapshotStore taskSnapshotStore,
      TaskRunStore taskRunStore) {
    this(queue, agentWorkers, taskSnapshotStore, taskRunStore, new RuntimeProperties());
  }

  /**
   * 启动 Redis 轮询线程和任务执行线程池。
   *
   * <p>如果 {@code personaos.runtime.worker.enabled=false}，本方法只记录日志并跳过启动， 方便测试或单独验证 Dispatcher。
   */
  @PostConstruct
  public void startConsuming() {
    if (!runtimeProperties.getWorker().isEnabled()) {
      log.info("[worker] task poller disabled");
      return;
    }

    int threadPoolSize = Math.max(1, runtimeProperties.getWorker().getThreadPoolSize());
    long pollIntervalMs = Math.max(10, runtimeProperties.getWorker().getPollIntervalMs());
    executor = Executors.newFixedThreadPool(threadPoolSize);
    pollingThread = new Thread(() -> pollLoop(pollIntervalMs));
    pollingThread.setName("task-poller");
    pollingThread.setDaemon(true);
    pollingThread.start();
  }

  /** 停止轮询线程并关闭执行线程池。 */
  @PreDestroy
  public void shutdown() {
    if (pollingThread != null) {
      pollingThread.interrupt();
    }
    if (executor != null) {
      executor.shutdownNow();
    }
    heartbeatExecutor.shutdownNow();
  }

  void processTask(TaskMessage task) {
    log.info("[worker] processing task id={} type={}", task.getTaskId(), task.getTaskType());
    // 与 Dispatcher 共用原子领取：并发下同一任务只会被领取一次，杜绝 Redis 快路与
    // DB 调度路双执行。领取失败说明任务已被他人领取或不可领取，直接跳过。
    String leaseOwner = WORKER_NAME + ":" + UUID.randomUUID();
    Optional<TaskState> claimed =
        taskSnapshotStore.tryClaim(task.getTaskId(), leaseOwner, leaseDuration());
    if (claimed.isEmpty()) {
      log.warn("[worker] task not claimable id={}", task.getTaskId());
      return;
    }
    task.setRetryCount(claimed.get().getRetryCount() == null ? 0 : claimed.get().getRetryCount());
    runClaimed(task, leaseOwner);
  }

  /**
   * 拒绝没有领取标识的旧调用方式，防止重新读取并误用另一执行者的租约。
   *
   * @param task 已领取的任务消息
   * @throws IllegalArgumentException 必须改用携带唯一 leaseOwner 的重载
   * @deprecated 不允许执行缺少本次领取标识的任务
   */
  @Deprecated
  public void runClaimed(TaskMessage task) {
    throw new IllegalArgumentException(
        "runClaimed requires the unique lease owner returned by claim");
  }

  /**
   * 执行一个已领取（已处于 RUNNING）的任务，并在执行期间刷新租约。
   *
   * <p>{@code leaseOwner} 必须等于 {@code task_snapshot.claimed_by}。Redis 快路使用 {@code
   * worker:UUID}，Dispatcher 恢复路使用 {@code dispatcher:UUID}。如果这里写错，心跳会被 {@link
   * TaskSnapshotStore#renewLease} 拒绝，任务仍可能被租约回收。
   *
   * @param task 已领取的任务消息
   * @param leaseOwner 当前持有租约的执行者标识
   */
  public void runClaimed(TaskMessage task, String leaseOwner) {
    TaskHandler handler = resolveHandler(task, leaseOwner);
    TaskRun run = null;
    AtomicBoolean leaseLost = new AtomicBoolean(false);
    ScheduledFuture<?> heartbeat = startLeaseHeartbeat(task, leaseOwner, leaseLost);
    try {
      if (!taskSnapshotStore.renewLease(task.getTaskId(), leaseOwner, leaseDuration())) {
        return;
      }
      run = taskRunStore.start(task, handler.agentName());
      AgentRunResult result = handler.run(task);
      boolean committed = !leaseLost.get() && applyResult(task, result, leaseOwner);
      taskRunStore.finish(
          run, committed ? outcomeFor(result) : "LEASE_LOST", result.reason(), null);
    } catch (Exception e) {
      log.error("[worker] task failed id={}", task.getTaskId(), e);
      String outcome =
          leaseLost.get() ? "LEASE_LOST" : markRetryOrFailed(task, e.getMessage(), leaseOwner);
      if (run != null) {
        taskRunStore.finish(run, outcome, null, e.getMessage());
      }
    } finally {
      if (heartbeat != null) {
        heartbeat.cancel(false);
      }
    }
  }

  /**
   * 处理租约（Duration）。
   *
   * @return 返回值
   */
  private Duration leaseDuration() {
    return Duration.ofSeconds(Math.max(1, runtimeProperties.getDispatcher().getLeaseSeconds()));
  }

  /**
   * 为运行中的任务启动周期心跳。
   *
   * <p>心跳由运行时统一维护，而不是交给每个 Agent 自己维护。这样内容、研究、执行等不同 Agent 都不会重复实现租约逻辑，也不会因为某个业务 Agent 忘记续租而被误回收。
   *
   * @param task 已领取任务
   * @param leaseOwner 当前租约持有者
   * @param leaseLost 续租失败时设置，阻止本次执行继续提交结果
   * @return 可取消的心跳任务
   */
  private ScheduledFuture<?> startLeaseHeartbeat(
      TaskMessage task, String leaseOwner, AtomicBoolean leaseLost) {
    long heartbeatIntervalMs = heartbeatIntervalMs();
    return heartbeatExecutor.scheduleAtFixedRate(
        () -> {
          try {
            if (!taskSnapshotStore.renewLease(task.getTaskId(), leaseOwner, leaseDuration())) {
              leaseLost.set(true);
            }
          } catch (Exception e) {
            leaseLost.set(true);
            log.warn("[worker] heartbeat failed taskId={}", task.getTaskId(), e);
          }
        },
        heartbeatIntervalMs,
        heartbeatIntervalMs,
        TimeUnit.MILLISECONDS);
  }

  /**
   * 计算实际心跳间隔。
   *
   * <p>配置值只作为上限。实际间隔不得超过租约时长三分之一，确保至少有多次心跳机会， 避免线程调度抖动或一次数据库写入失败就让长任务临近过期。
   *
   * @return 心跳间隔毫秒，最小 100ms
   */
  private long heartbeatIntervalMs() {
    long leaseMillis = Math.max(100, leaseDuration().toMillis());
    long configured = runtimeProperties.getWorker().getHeartbeatIntervalMs();
    long leaseBased = Math.max(100, leaseMillis / 3);
    if (configured <= 0) {
      return leaseBased;
    }
    return Math.max(100, Math.min(configured, leaseBased));
  }

  /**
   * 轮询（Loop）。
   *
   * @param pollIntervalMs 参数
   */
  private void pollLoop(long pollIntervalMs) {
    log.info("[worker] task poller started");
    while (!Thread.currentThread().isInterrupted()) {
      try {
        TaskMessage task = queue.poll();
        if (task != null) {
          executor.submit(() -> processTask(task));
        } else {
          Thread.sleep(pollIntervalMs);
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      } catch (Exception e) {
        log.error("[worker] polling failed", e);
      }
    }
  }

  /**
   * 解析并确定结果（Handler）。
   *
   * @param task 参数
   * @return 返回值
   */
  private TaskHandler resolveHandler(TaskMessage task, String leaseOwner) {
    TaskRunContext context = TaskRunContext.from(task, leaseOwner);
    Optional<AgentWorker> matchedAgent =
        agentWorkers.stream().filter(agent -> agent.supports(context)).findFirst();
    if (matchedAgent.isPresent()) {
      AgentWorker agent = matchedAgent.get();
      return new TaskHandler(agent.agentName(), ignored -> agent.run(context));
    }

    return new TaskHandler(
        "unknown", ignored -> AgentRunResult.failed("unknown task type: " + task.getTaskType()));
  }

  /**
   * 应用规则或变更（Result）。
   *
   * @param task 参数
   * @param result 参数
   * @param leaseOwner 本次领取标识
   * @return 数据库接受当前执行者提交时为 true
   */
  private boolean applyResult(TaskMessage task, AgentRunResult result, String leaseOwner) {
    if (resultCommitter != null) return resultCommitter.commit(task, result, leaseOwner);
    return taskSnapshotStore.finishClaim(
        task.getTaskId(),
        leaseOwner,
        result.status(),
        result.currentStep(),
        result.reason(),
        result.draftId(),
        null);
  }

  /**
   * 失败后重投或落败。
   *
   * <p>顺序约定"DB 先行、Redis 仅作唤醒信号"：先在一个事务里落好 retryCount 与 READY 状态（{@link
   * TaskSnapshotStore#finishClaim}），再推 Redis。这样 Redis 推送失败也只是 唤醒延迟——任务已是 READY，Dispatcher 的 DB
   * 扫描会兜底捞起；反过来（旧实现先推 Redis）则会出现"队列里有消息但 DB 还是 RUNNING"的记账错乱。
   *
   * @param task 任务消息
   * @param reason 失败原因
   * @param leaseOwner 本次领取标识，不能从重新读取的任务快照替换
   * @return 本次运行的 outcome
   */
  private String markRetryOrFailed(TaskMessage task, String reason, String leaseOwner) {
    if (!queue.canRetry(task)) {
      return taskSnapshotStore.finishClaim(
              task.getTaskId(), leaseOwner, TaskStatus.FAILED, TaskStep.FAILED, reason, null, null)
          ? TaskRunStore.OUTCOME_FAILED
          : "LEASE_LOST";
    }
    task.setRetryCount(task.getRetryCount() + 1);
    if (!taskSnapshotStore.finishClaim(
        task.getTaskId(),
        leaseOwner,
        TaskStatus.READY,
        TaskStep.RETRY_QUEUED,
        reason,
        null,
        task.getRetryCount())) {
      return "LEASE_LOST";
    }
    if (!queue.pushRetry(task)) {
      log.warn(
          "[worker] retry push to redis failed, dispatcher will pick it up | ID:{}",
          task.getTaskId());
    }
    return TaskRunStore.OUTCOME_REQUEUED;
  }

  private String outcomeFor(AgentRunResult result) {
    if (TaskStatus.SUSPENDED.equals(result.status())) {
      return TaskRunStore.OUTCOME_SUSPENDED;
    }
    if (TaskStatus.FAILED.equals(result.status())) {
      return TaskRunStore.OUTCOME_FAILED;
    }
    return TaskRunStore.OUTCOME_SUCCESS;
  }

  private record TaskHandler(String agentName, HandlerExecutor executor) {

    AgentRunResult run(TaskMessage task) throws Exception {
      return executor.run(task);
    }
  }

  @FunctionalInterface
  private interface HandlerExecutor {

    AgentRunResult run(TaskMessage task) throws Exception;
  }
}
