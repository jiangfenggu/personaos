package com.personaos.runtime;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 任务状态流转白名单。
 *
 * <p>这里采用显式白名单，而不是在各个 Service 里用 if/else 临时判断。
 * 原因是任务调度器属于系统内核，任何非法流转都可能导致重复发送消息、
 * 跳过审批或任务无法恢复。集中白名单可以让后续审计非常直接。</p>
 */
public final class TaskTransitionPolicy {

    private static final Map<TaskStatus, Set<TaskStatus>> ALLOWED_TRANSITIONS =
            new EnumMap<>(TaskStatus.class);

    static {
        // QUEUED 只表示任务已经创建，不能直接执行；必须先晋升到 READY。
        ALLOWED_TRANSITIONS.put(TaskStatus.QUEUED, EnumSet.of(
                TaskStatus.READY,
                TaskStatus.BLOCKED
        ));

        // READY 是 Worker 或未来 Dispatcher 领取任务的唯一前置状态。
        ALLOWED_TRANSITIONS.put(TaskStatus.READY, EnumSet.of(
                TaskStatus.RUNNING,
                TaskStatus.BLOCKED
        ));

        // RUNNING -> READY 用于失败重试或后续 lease 超时回收；最终失败才进入 FAILED。
        ALLOWED_TRANSITIONS.put(TaskStatus.RUNNING, EnumSet.of(
                TaskStatus.READY,
                TaskStatus.SUSPENDED,
                TaskStatus.BLOCKED,
                TaskStatus.DONE,
                TaskStatus.FAILED
        ));

        ALLOWED_TRANSITIONS.put(TaskStatus.SUSPENDED, EnumSet.of(
                TaskStatus.RESUMED,
                TaskStatus.BLOCKED,
                TaskStatus.FAILED
        ));

        ALLOWED_TRANSITIONS.put(TaskStatus.RESUMED, EnumSet.of(
                TaskStatus.READY,
                TaskStatus.RUNNING,
                TaskStatus.SUSPENDED,
                TaskStatus.BLOCKED,
                TaskStatus.DONE,
                TaskStatus.FAILED
        ));

        ALLOWED_TRANSITIONS.put(TaskStatus.BLOCKED, EnumSet.of(
                TaskStatus.READY,
                TaskStatus.FAILED,
                TaskStatus.ARCHIVED
        ));

        ALLOWED_TRANSITIONS.put(TaskStatus.DONE, EnumSet.of(TaskStatus.ARCHIVED));
        ALLOWED_TRANSITIONS.put(TaskStatus.FAILED, EnumSet.of(TaskStatus.ARCHIVED));
        ALLOWED_TRANSITIONS.put(TaskStatus.ARCHIVED, EnumSet.noneOf(TaskStatus.class));
    }
    /**
     * 工具类私有构造，禁止实例化。
     */

    private TaskTransitionPolicy() {
    }

    /**
     * 校验任务状态流转是否合法。
     *
     * <p>首次写入任务时，旧状态为 {@code null}，只允许进入 {@link TaskStatus#QUEUED}。
     * 后续所有状态变化必须出现在白名单中，避免任务绕过 READY、审批或归档边界。</p>
     *
     * @param taskId 任务 ID
     * @param from 当前状态，首次创建任务时为 null
     * @param to 目标状态
     * @throws IllegalStateException 当状态流转不在白名单内时抛出
     */
    public static void assertAllowed(String taskId, TaskStatus from, TaskStatus to) {
        if (from == null) {
            if (to == TaskStatus.QUEUED) {
                return;
            }
            throw new IllegalStateException("任务 " + taskId + " 首次状态必须是 QUEUED，不能是 " + to);
        }

        if (from == to) {
            return;
        }

        Set<TaskStatus> allowedTargets = ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
        if (!allowedTargets.contains(to)) {
            throw new IllegalStateException(
                    "任务 " + taskId + " 非法状态流转：" + from + " -> " + to);
        }
    }
}
