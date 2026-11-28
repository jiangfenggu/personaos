package com.personaos.runtime;

/**
 * 任务不存在异常。
 *
 * <p>查询接口需要把“参数合法但任务不存在”稳定映射成 404，
 * 所以单独定义一个异常类型，避免和普通参数错误混在一起。</p>
 *
 * @since 0.0.1
 */
public class TaskNotFoundException extends RuntimeException {

    /**
     * 使用任务 ID 构造异常。
     *
     * @param taskId 不存在的任务 ID
     */
    public TaskNotFoundException(String taskId) {
        super("task not found: " + taskId);
    }
}
