package com.personaos.dream;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 做梦机制的夜间定时入口。
 *
 * <p>默认每天 03:30 运行一次，配置项是 {@code personaos.dream.cron}。它复盘最近
 * 24 小时的数据，并把新发现的洞察写入 {@code dream_insight}。该任务不会自动批准、
 * 拒绝或执行洞察建议。</p>
 *
 * <p>如果要关闭或调整调度，应在 Spring Scheduling 配置和应用配置中处理；业务代码层面
 * 仍可以通过 {@link DreamInsightService#runDreamForLastHours(int)} 手动补跑。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NightlyDreamJob {

    private final DreamInsightService dreamInsightService;

    /**
     * 运行最近 24 小时的夜间复盘。
     *
     * <p>cron 默认值 {@code 0 30 3 * * *} 表示每天 03:30。只在生成了新洞察时打印日志，
     * 避免每天无结果时产生噪音。</p>
     */
    @Scheduled(cron = "${personaos.dream.cron:0 30 3 * * *}")
    public void runNightlyDream() {
        var insights = dreamInsightService.runDreamForLastHours(24);
        if (!insights.isEmpty()) {
            log.info("[dream] generated insights count={}", insights.size());
        }
    }
}
