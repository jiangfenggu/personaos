package com.personaos.runtime;

import com.personaos.approval.service.DraftService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 长任务执行引擎。
 *
 * <p><b>当前未被生产主链路使用。</b>微信消息、主人命令、定时研究任务和内容任务都已经通过
 * {@link TaskQueue} 入队，再由 {@link TaskWorker} / {@link TaskDispatcher} 分发到对应
 * {@code AgentWorker}。本类没有 Controller、定时任务或事件监听器调用入口，只作为早期长任务
 * 实现的遗留兼容代码保留，方便对照旧状态机迁移历史。</p>
 *
 * <p>新代码不要继续扩展或调用本类。若未来确实需要重新启用类似能力，应优先实现新的
 * {@code AgentWorker}，并复用 {@link TaskQueue}、{@link TaskSnapshotStore} 和
 * {@code TaskCheckpointStore}，保证任务仍走统一的 PostgreSQL 事实源、原子领取和断点恢复链路。
 * 即使临时调用本类，也必须通过 {@link TaskSnapshotStore#tryClaim} 领取任务，避免绕过运行时
 * 原子领取机制。</p>
 *
 * @deprecated 当前生产链路无调用入口，仅保留为遗留兼容参考；新任务应通过 {@link TaskQueue}
 * 和 {@link com.personaos.agent.AgentWorker} 实现
 */
@Deprecated(since = "2026-07-07", forRemoval = false)
@Slf4j
@Service
@RequiredArgsConstructor
public class LongTaskEngine {

    private static final String WORKER_NAME = "long-task-engine";
    private static final Duration LEGACY_LEASE = Duration.ofMinutes(5);

    private final TaskSnapshotStore snapshotStore;
    private final DraftService draftService;

    /**
     * 执行一个社交回复长任务。
     *
     * <p>这是保留给长任务/断点续跑的兼容入口。它仍然必须遵守正式状态机：
     * 任务先创建为 QUEUED，再晋升 READY，最后通过 {@link TaskSnapshotStore#tryClaim}
     * 原子领取为 RUNNING。无法领取时说明任务已被其他执行者处理，本方法直接返回。</p>
     *
     * @param taskId 任务 ID
     * @param fromId 原始发送人 ID
     * @param fromName 原始发送人昵称
     * @param content 原始消息内容
     */
    public void executeSocialReply(String taskId, String fromId,
                                   String fromName, String content) {
        log.info("[LongTask] start social reply | taskId:{}", taskId);

        snapshotStore.save(TaskState.builder()
                .taskId(taskId)
                .taskType(TaskTypes.SOCIAL_REPLY)
                .status(TaskStatus.QUEUED)
                .currentStep(TaskStep.QUEUED)
                .fromId(fromId)
                .fromName(fromName)
                .content(content)
                .createdAt(LocalDateTime.now())
                .build());
        snapshotStore.markReady(taskId, "long task created and ready for execution");

        try {
            Optional<TaskState> claimed = snapshotStore.tryClaim(taskId, WORKER_NAME, LEGACY_LEASE);
            if (claimed.isEmpty()) {
                log.warn("[LongTask] task not claimable | taskId:{}", taskId);
                return;
            }
            snapshotStore.updateStatus(taskId, TaskStatus.RUNNING, TaskStep.COGNITION, null);
            log.debug("[LongTask] cognition passed | taskId:{}", taskId);

            snapshotStore.updateStatus(taskId, TaskStatus.RUNNING, TaskStep.GENERATE_DRAFT, null);
            String draftId = draftService.saveDraftAndNotify(
                    taskId,
                    fromId,
                    fromName,
                    content,
                    "草稿内容由 ClaudeService 生成",
                    "LONG_TASK_ENGINE"
            );

            snapshotStore.updateStatus(
                    taskId,
                    TaskStatus.SUSPENDED,
                    TaskStep.AWAITING_APPROVAL,
                    "draft awaiting owner approval",
                    draftId
            );
            log.info("[LongTask] suspended for approval | taskId:{} draftId:{}", taskId, draftId);
        } catch (Exception e) {
            snapshotStore.updateStatus(taskId, TaskStatus.FAILED, TaskStep.FAILED, e.getMessage());
            log.error("[LongTask] execution failed | taskId:{}", taskId, e);
        }
    }

    /**
     * 主人确认发送后，先记录 RESUMED，再进入 DONE。
     *
     * @param taskId 任务 ID
     */
    public void completeTask(String taskId) {
        if (snapshotStore.load(taskId) == null) {
            return;
        }
        snapshotStore.updateStatus(taskId, TaskStatus.RESUMED, TaskStep.SENDING, null);
        snapshotStore.updateStatus(taskId, TaskStatus.DONE, TaskStep.COMPLETED, null);
        log.info("[LongTask] completed | taskId:{}", taskId);
    }

    /**
     * 主人拒绝、审批超时或执行异常时进入 FAILED。
     *
     * @param taskId 任务 ID
     * @param reason 失败原因
     */
    public void failTask(String taskId, String reason) {
        if (snapshotStore.load(taskId) == null) {
            return;
        }
        snapshotStore.updateStatus(taskId, TaskStatus.FAILED, TaskStep.FAILED, reason);
        log.info("[LongTask] failed | taskId:{} reason:{}", taskId, reason);
    }
}
