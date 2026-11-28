package com.personaos.agent;

/**
 * Agent 执行单元的统一接口。
 *
 * <p>第一轮只接入 {@code SocialAgentWorker}，但接口提前保留给
 * Research、Content、Execution 等后续 Agent。调度层只依赖本接口，
 * 不直接依赖具体业务类，这样后续引入 TaskDispatcher 时可以平滑迁移。</p>
 */
public interface AgentWorker {

    /**
     * 返回 Agent 名称。
     *
     * @return Agent 名称，例如 {@code social}
     */
    default String agentName() {
        return descriptor().name();
    }

    AgentDescriptor descriptor();

    /**
     * 判断当前 Agent 是否支持这个任务。
     *
     * @param context 任务运行上下文
     * @return 支持则返回 true
     */
    default boolean supports(TaskRunContext context) {
        return context != null && descriptor().supports(context.taskType());
    }

    /**
     * 执行任务并返回统一状态结果。
     *
     * @param context 任务运行上下文
     * @return Agent 执行结果
     * @throws Exception 当任务执行过程中出现不可在 Agent 内部处理的异常时抛出
     */
    AgentRunResult run(TaskRunContext context) throws Exception;
}
