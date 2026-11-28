package com.personaos.orchestration;

import java.util.List;
import java.util.Map;

/**
 * 一份静态计划模板：某任务类型要按顺序执行哪些步骤。
 *
 * <p>一期由 {@link PlanDefinitionRegistry} 硬编码注册；二期计划来源扩展到
 * ProceduralMemoryService（plan_source=PROCEDURAL_MEMORY）。</p>
 *
 * @param taskType 适用的任务类型
 * @param steps 按执行顺序排列的步骤模板
 */
public record PlanDefinition(String taskType, List<StepTemplate> steps) {

    /**
     * 步骤模板。
     *
     * @param stepKey 步骤唯一键（计划内唯一，与 checkpoint step_key 对齐）
     * @param stepType 步骤类型，见 {@link TaskPlanStep} 的 TYPE_ 常量
     * @param input 静态输入参数；执行时上一步输出以 key="prev" 注入副本
     * @param maxRetries 步骤级重试上限（至少 1）
     */
    public record StepTemplate(String stepKey, String stepType, Map<String, Object> input, int maxRetries) {

        public static StepTemplate of(String stepKey, String stepType, Map<String, Object> input) {
            return new StepTemplate(stepKey, stepType, input, 1);
        }
    }
}
