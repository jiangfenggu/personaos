package com.personaos.orchestration;

import com.personaos.runtime.TaskTypes;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 静态计划模板注册表（一期）。
 *
 * <p>taskType → 步骤模板的映射硬编码在这里，让"某类任务怎么一步步做"有单一声明处，
 * 不再散落在各 AgentWorker 的 if 链里。二期在此处接
 * {@code ProceduralMemoryService.findBestPath} 作为第二计划来源。</p>
 */
@Service
public class PlanDefinitionRegistry {

    /**
     * 试点流水线：内部聚合复盘 → AI 提炼行动建议。
     *
     * <p>两步都无外部写副作用（复盘落库自幂等：同日重跑覆盖同一份报告），
     * 用于验证 plan 落库、步骤占位、输出传递与恢复语义。</p>
     */
    private static final PlanDefinition RESEARCH_PIPELINE = new PlanDefinition(
            TaskTypes.RESEARCH_PIPELINE,
            List.of(
                    PlanDefinition.StepTemplate.of(
                            "collect_daily_review", TaskPlanStep.TYPE_INTERNAL,
                            Map.of("action", "daily_review", "windowHours", 24)),
                    new PlanDefinition.StepTemplate(
                            "summarize_actions", TaskPlanStep.TYPE_AI_CALL,
                            Map.of("systemPrompt", "你是运行复盘助手。根据给出的系统复盘内容，"
                                    + "提炼最多 3 条下一步行动建议，每条一行，不要输出其他内容。"),
                            2)
            ));

    private static final Map<String, PlanDefinition> DEFINITIONS = Map.of(
            RESEARCH_PIPELINE.taskType(), RESEARCH_PIPELINE
    );

    /**
     * 查找任务类型对应的计划模板。
     *
     * @param taskType 任务类型
     * @return 模板；该类型不走编排时为空
     */
    public Optional<PlanDefinition> find(String taskType) {
        return Optional.ofNullable(DEFINITIONS.get(taskType));
    }

    /** 判断任务类型是否由编排器接管。 */
    public boolean supports(String taskType) {
        return DEFINITIONS.containsKey(taskType);
    }
}
