package com.personaos.memory.longterm.service;

import com.personaos.config.MemoryProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 记忆进化的夜间定时入口。默认每天 04:00（梦境复盘 03:30 之后）。
 *
 * <p>进化默认关闭（{@code personaos.memory.evolution.enabled=false}）。即使 cron 触发，未启用时也直接返回，
 * 不会改写任何记忆状态。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryEvolutionJob {

    private final MemoryEvolutionService memoryEvolutionService;
    private final MemoryProperties memoryProperties;
    /**
     * 夜间记忆演化任务入口（定时调度）。
     */

    @Scheduled(cron = "${personaos.memory.evolution.cron:0 0 4 * * *}")
    public void runNightlyEvolution() {
        if (!memoryProperties.getEvolution().isEnabled()) {
            return;
        }
        MemoryEvolutionService.EvolutionResult result = memoryEvolutionService.evolve();
        if (result.exactMerged() > 0 || result.similarMerged() > 0
                || result.forgotten() > 0 || result.proposedRules() > 0) {
            log.info("[memory-evolution] nightly done exactMerged={} similarMerged={} forgotten={} proposedRules={}",
                    result.exactMerged(), result.similarMerged(), result.forgotten(), result.proposedRules());
        }
    }
}
