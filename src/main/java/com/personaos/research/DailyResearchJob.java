package com.personaos.research;

import com.personaos.runtime.TaskQueue;
import com.personaos.runtime.TaskTypes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.LocalDate;

/**
 * 每日复盘的定时入口。
 *
 * <p>默认每天 07:00 入队一个 {@code RESEARCH_DAILY_REVIEW} 任务（配置项
 * {@code personaos.research.cron}）。任务走完整的队列 → Worker/Dispatcher →
 * {@code ResearchAgentWorker} 路径，因此这同时是多 Agent 调度的端到端验证。</p>
 *
 * <p>这里只负责"何时触发"，不直接生成报告；复盘逻辑在 {@link DailyReviewService}，
 * 由研究 Agent 在运行时调用。低优先级入队，不抢占社交回复和主人命令。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyResearchJob {

    private static final int LOW_PRIORITY = 5;

    private final TaskQueue taskQueue;
    /**
     * 定时触发每日研究复盘任务。
     */

    @Scheduled(cron = "${personaos.research.cron:0 0 7 * * *}")
    public void scheduleDailyReview() {
        // Match the scheduler's server-local business date; multiple instances and reruns
        // on the same date must accept the same task rather than duplicate reports.
        String taskId = taskQueue.submitSystemTask(TaskTypes.RESEARCH_DAILY_REVIEW, "{}", LOW_PRIORITY,
                "schedule:daily-research", LocalDate.now().toString());
        log.info("[research] 已入队每日复盘任务 id={}", taskId);
    }
}
