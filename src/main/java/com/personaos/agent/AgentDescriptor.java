package com.personaos.agent;

import com.personaos.security.RiskLevel;

import java.util.Set;

/**
 * Agent 能力描述符。
 *
 * <p>用于向运行时声明某个 Agent 能处理哪些任务类型、默认风险等级、并发上限以及
 * 是否默认需要人工审批。调度层据此做路由与安全门禁，而不是硬编码 Agent 名称。</p>
 *
 * @param name Agent 名称，与任务快照中的 {@code agentName} 对应
 * @param lane 执行泳道，用于资源隔离或优先级分组
 * @param supportedTaskTypes 支持的任务类型集合
 * @param maxConcurrency 该 Agent 允许的最大并发执行数
 * @param defaultRisk 默认风险等级
 * @param requiresApprovalByDefault 是否默认要求人工审批
 * @param resourceLockTypes 执行时需要占用的资源锁类型
 */
public record AgentDescriptor(
        String name,
        String lane,
        Set<String> supportedTaskTypes,
        int maxConcurrency,
        RiskLevel defaultRisk,
        boolean requiresApprovalByDefault,
        Set<String> resourceLockTypes
) {
    /**
     * 判断该 Agent 是否支持指定任务类型。
     *
     * @param taskType 任务类型，允许为 {@code null}
     * @return 支持返回 {@code true}，否则 {@code false}
     */
    public boolean supports(String taskType) {
        return taskType != null && supportedTaskTypes != null && supportedTaskTypes.contains(taskType);
    }
}
