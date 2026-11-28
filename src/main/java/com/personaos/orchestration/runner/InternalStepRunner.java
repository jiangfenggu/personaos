package com.personaos.orchestration.runner;

import com.personaos.orchestration.StepRunner;
import com.personaos.orchestration.TaskPlanStep;
import com.personaos.research.DailyReviewService;
import com.personaos.research.ResearchReport;
import java.time.LocalDateTime;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * INTERNAL 步骤执行器：进程内业务动作。
 *
 * <p>一期只承载 {@code action=daily_review}（复盘聚合，同日重跑覆盖同一份报告、自幂等）。 后续内部动作按 action 分支扩展；出现第三个 action
 * 时再拆子执行器。
 */
@Component
@RequiredArgsConstructor
public class InternalStepRunner implements StepRunner {

  private final DailyReviewService dailyReviewService;
  private final com.personaos.orchestration.PlanV2Store plans;
  private final com.fasterxml.jackson.databind.ObjectMapper json;

  @Override
  public String stepType() {
    return TaskPlanStep.TYPE_INTERNAL;
  }

  @Override
  public StepResult run(StepRunContext context) {
    String action = String.valueOf(context.input().getOrDefault("action", ""));
    if ("save_report".equals(action)) {
      if (context.runContext() == null) return StepResult.failed("report requires claimed context");
      try {
        var report = json.readTree(String.valueOf(context.input().get("reportText")));
        if (!report.path("title").isTextual()
            || report.path("title").asText().isBlank()
            || report.path("title").asText().length() > 200
            || !report.path("summary").isTextual()
            || report.path("summary").asText().isBlank()
            || report.path("summary").asText().length() > 20000
            || !report.path("actions").isArray()
            || report.path("actions").size() > 20)
          return StepResult.failed("report requires title, summary, actions");
        for (var item : report.path("actions"))
          if (!item.isTextual() || item.asText().length() > 2000)
            return StepResult.failed("invalid action item");
        java.util.Map<String, Object> value =
            json.convertValue(
                report,
                new com.fasterxml.jackson.core.type.TypeReference<
                    java.util.Map<String, Object>>() {});
        return StepResult.done(plans.report(context, value));
      } catch (Exception e) {
        return StepResult.failed("report validation or persistence failed");
      }
    }
    if ("daily_review".equals(action) || "collect_research".equals(action)) {
      int windowHours = intOf(context.input().get("windowHours"), 24);
      LocalDateTime to = LocalDateTime.now();
      ResearchReport report = dailyReviewService.generate(to.minusHours(windowHours), to);
      return StepResult.done(
          Map.of(
              "reportId", report.getId(),
              "reportDate", String.valueOf(report.getReportDate()),
              "summary", report.getSummary() == null ? "" : report.getSummary()));
    }
    return StepResult.failed("unknown internal action: " + action);
  }

  private int intOf(Object value, int fallback) {
    if (value instanceof Number number) {
      return number.intValue();
    }
    try {
      return Integer.parseInt(String.valueOf(value));
    } catch (Exception e) {
      return fallback;
    }
  }
}
