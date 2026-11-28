package com.personaos.agent;

import com.personaos.runtime.TaskMessage;

/**
 * Agent 执行时看到的任务上下文。
 *
 * <p>业务载荷来自队列消息，leaseOwner 由 Worker 在数据库领取后单独注入。
 * 队列不能自行提供领取凭据；计划步骤写入必须核对这个凭据。</p>
 *
 * @param taskId 任务 ID
 * @param taskType 任务类型
 * @param payload 任务载荷，当前为 JSON 字符串
 * @param retryCount 当前重试次数
 * @param leaseOwner 本次数据库领取的唯一标识；未领取的只读上下文为 null
 */
public record TaskRunContext(String taskId, String taskType, String payload, int retryCount, String leaseOwner) {

    /** 兼容仅解析任务载荷的调用；此上下文不具备计划步骤写入权限。 */
    public TaskRunContext(String taskId, String taskType, String payload, int retryCount) {
        this(taskId, taskType, payload, retryCount, null);
    }

    /**
     * 从队列消息创建 Agent 上下文。
     *
     * @param task 队列任务消息
     * @return Agent 运行上下文
     */
    public static TaskRunContext from(TaskMessage task) {
        return new TaskRunContext(task.getTaskId(), task.getTaskType(), task.getPayload(), task.getRetryCount());
    }

    /**
     * Worker 将本次领取凭据绑定到业务上下文，不能从任务载荷恢复或猜测此凭据。
     * @param task 已领取的任务
     * @param leaseOwner 本次租约标识
     * @return 带租约身份的执行上下文
     */
    public static TaskRunContext from(TaskMessage task, String leaseOwner) {
        return new TaskRunContext(task.getTaskId(), task.getTaskType(), task.getPayload(), task.getRetryCount(), leaseOwner);
    }
}
