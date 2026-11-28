package com.personaos.runtime;

import com.personaos.config.RuntimeProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * PostgreSQL 任务调度器：让运行时可恢复。
 *
 * <p>在引入本类之前，{@link TaskWorker} 仅从 Redis 队列取任务，task_snapshot 只是快照。
 * 一旦 Redis 丢失调度信号，或进程在执行过程中崩溃，处于 {@code READY} / {@code RUNNING}
 * 的任务就再也无人处理——任务"蒸发"。这违背了系统说明里"长任务宕机后从断点续跑"的承诺。</p>
 *
 * <p>Dispatcher 把 PostgreSQL 变成真正可领取的任务事实源，每轮做两件事：</p>
 * <ol>
 *   <li><b>回收过期租约</b>：把 lease 已过期的 {@code RUNNING} 任务退回 {@code READY}，
 *       这覆盖"执行者崩溃 / 卡死"的恢复场景。</li>
 *   <li><b>领取并执行</b>：扫描可领取的 {@code READY} 任务，用
 *       {@link TaskSnapshotStore#tryClaim} 原子领取，赢得领取后交给
 *       {@link TaskWorker#runClaimed} 执行。这覆盖"Redis 丢信号"的恢复场景。</li>
 * </ol>
 *
 * <p>与 {@link TaskWorker} 的 Redis 快路<b>共用同一个原子 claim</b>，因此两条路径并发时
 * 同一任务只会被执行一次。Redis 在新架构下退化为"唤醒信号"，不再是任务事实来源。</p>
 *
 * <p>当前 MVP 在调度线程内同步执行领取到的任务，适合恢复场景下的低频补偿。若未来恢复量
 * 增大，可改为提交线程池；真正的多进程并发原子性需要 Testcontainers + PostgreSQL 集成测试覆盖。</p>
 */
@Slf4j
@Service
public class TaskDispatcher {

    private static final String DISPATCHER_NAME = "dispatcher";

    private final TaskSnapshotStore snapshotStore;
    private final TaskWorker taskWorker;
    private final RuntimeProperties runtimeProperties;

    private Thread scanThread;
    /**
     * 构造任务分发器。
     *
     * @param snapshotStore 任务快照存储
     */

    public TaskDispatcher(TaskSnapshotStore snapshotStore,
                          TaskWorker taskWorker,
                          RuntimeProperties runtimeProperties) {
        this.snapshotStore = snapshotStore;
        this.taskWorker = taskWorker;
        this.runtimeProperties = runtimeProperties;
    }
    /**
     * 启动分发循环，开始从队列拉取并派发任务。
     */

    @PostConstruct
    public void start() {
        if (!runtimeProperties.getDispatcher().isEnabled()) {
            log.info("[dispatcher] disabled; runtime falls back to Redis-only mode");
            return;
        }
        scanThread = new Thread(this::scanLoop);
        scanThread.setName("task-dispatcher");
        scanThread.setDaemon(true);
        scanThread.start();
        log.info("[dispatcher] started, scanInterval={}ms lease={}s",
                runtimeProperties.getDispatcher().getScanIntervalMs(),
                runtimeProperties.getDispatcher().getLeaseSeconds());
    }
    /**
     * 停止分发循环并释放资源。
     */

    @PreDestroy
    public void stop() {
        if (scanThread != null) {
            scanThread.interrupt();
        }
    }
    /**
     * 扫描（Loop）。
     */

    private void scanLoop() {
        long interval = Math.max(100, runtimeProperties.getDispatcher().getScanIntervalMs());
        while (!Thread.currentThread().isInterrupted()) {
            try {
                runOnce();
                Thread.sleep(interval);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.error("[dispatcher] scan cycle failed", e);
            }
        }
    }

    /**
     * 执行一轮调度：先回收过期租约，再领取并执行可领取任务。
     *
     * <p>抽成包级方法，便于在不启动后台线程的情况下单元测试一轮调度行为。</p>
     */
    void runOnce() {
        int batchSize = Math.max(1, runtimeProperties.getDispatcher().getBatchSize());
        snapshotStore.reclaimExpiredLeases(batchSize);
        dispatchClaimable(batchSize);
    }
    /**
     * 分发（Claimable）。
     *
     * @param batchSize 参数
     */

    private void dispatchClaimable(int batchSize) {
        List<TaskState> claimable = snapshotStore.findClaimable(batchSize);
        Duration lease = Duration.ofSeconds(Math.max(1, runtimeProperties.getDispatcher().getLeaseSeconds()));
        for (TaskState candidate : claimable) {
            if (!StringUtils.hasText(candidate.getPayload())) {
                // V6 之前创建、或入队时未落 payload 的历史任务无法脱离 Redis 重建，跳过避免空跑。
                log.warn("[dispatcher] skip task without payload id={}", candidate.getTaskId());
                continue;
            }
            String leaseOwner = DISPATCHER_NAME + ":" + java.util.UUID.randomUUID();
            Optional<TaskState> claimed = snapshotStore.tryClaim(candidate.getTaskId(), leaseOwner, lease);
            if (claimed.isEmpty()) {
                // 被 Worker 的 Redis 快路或另一个 Dispatcher 抢先领取，正常跳过。
                continue;
            }
            log.info("[dispatcher] recovered task id={} type={}",
                    candidate.getTaskId(), candidate.getTaskType());
            taskWorker.runClaimed(toMessage(claimed.get()), leaseOwner);
        }
    }

    /**
     * 从任务快照重建可执行的 {@link TaskMessage}。
     *
     * <p>retryCount 来自 task_snapshot.retry_count。这样即使 Redis 中的重试消息丢失，
     * Dispatcher 也不会把失败任务的重试预算重置为 0。</p>
     */
    private TaskMessage toMessage(TaskState state) {
        return TaskMessage.builder()
                .taskId(state.getTaskId())
                .taskType(state.getTaskType())
                .priority(state.getPriority() == null ? 3 : state.getPriority())
                .payload(state.getPayload())
                .createdAt(state.getCreatedAt())
                .retryCount(state.getRetryCount() == null ? 0 : state.getRetryCount())
                .build();
    }
}
