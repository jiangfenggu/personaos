package com.personaos.research;

import com.personaos.runtime.TaskQueue;
import com.personaos.runtime.TaskTypes;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 研究 Agent 复盘的查询与触发接口。
 *
 * <p>控制台用只读接口展示"系统每日复盘"；{@code POST /pipeline} 是多步编排 M1 的
 * 试点触发入口——入队 RESEARCH_PIPELINE 任务，由 PlanExecutor 按持久化计划执行。</p>
 */
@RestController
@RequestMapping("/api/research")
@RequiredArgsConstructor
public class ResearchController {

    private static final int LOW_PRIORITY = 5;

    private final DailyReviewService dailyReviewService;
    private final TaskQueue taskQueue;
    private final com.personaos.security.AdminHttpGuard adminHttpGuard;

    /**
     * 最新一份每日复盘。没有则返回 204。
     */
    @GetMapping("/daily/latest")
    public ResponseEntity<ResearchReport> latest() {
        ResearchReport report = dailyReviewService.latest();
        return report == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(report);
    }

    /**
     * 最近若干份每日复盘。
     *
     * @param limit 返回条数，默认 14
     */
    @GetMapping("/daily")
    public List<ResearchReport> recent(@RequestParam(defaultValue = "14") int limit) {
        return dailyReviewService.recent(limit);
    }

    /**
     * 手动触发一次编排试点流水线（复盘聚合 → AI 提炼行动建议）。
     *
     * @return 已入队的任务 ID
     */
    public ResponseEntity<?> triggerPipeline(String token) { return triggerPipeline(token, null); }

    /** @param token 管理令牌 @param key 同一次研究提交的稳定键 @return 已接收任务 */
    @PostMapping("/pipeline")
    public ResponseEntity<?> triggerPipeline(
            @org.springframework.web.bind.annotation.RequestHeader(value = com.personaos.security.AdminHttpGuard.HEADER, required = false) String token,
            @org.springframework.web.bind.annotation.RequestHeader(value = "Idempotency-Key", required = false) String key) {
        // Starting the pipeline consumes AI resources and creates durable tasks; require console authorization.
        var guard = adminHttpGuard.guard(token);
        if (guard != null) return guard;
        String taskId = key == null ? taskQueue.submitSystemTask(TaskTypes.RESEARCH_PIPELINE, "{}", LOW_PRIORITY)
                : taskQueue.submitSystemTask(TaskTypes.RESEARCH_PIPELINE, "{}", LOW_PRIORITY, "console:research", key);
        return ResponseEntity.ok(Map.of("taskId", taskId));
    }
}
