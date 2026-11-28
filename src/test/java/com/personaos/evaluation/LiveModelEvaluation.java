package com.personaos.evaluation;

import com.fasterxml.jackson.databind.*;
import com.personaos.ai.*;
import com.personaos.config.*;
import com.personaos.orchestration.DagValidator;
import com.personaos.security.OutboundHttp;
import java.nio.file.*;
import java.util.*;

/**
 * 显式运行的真实模型评测入口，不属于默认单元测试、不接触消息账号或业务数据库。 仍使用生产 DeepSeekService 和 AiRouterService；测试数据固定，密钥只从进程环境读取。
 * 判分验证结构、证据约束和参数保留，不能将少量固定样例的通过外推为模型全面正确。
 */
public final class LiveModelEvaluation {
  public static void main(String[] args) throws Exception {
    String key = System.getenv("PERSONAOS_AI_DEEPSEEK_API_KEY");
    if (key == null || key.isBlank())
      throw new IllegalStateException("DeepSeek credential is not configured");
    var json = new ObjectMapper();
    var config = new PersonaProperties();
    config.getAi().setActive("deepseek");
    config.getAi().getDeepseek().setApiKey(key);
    config.getAi().getDeepseek().setBaseUrl("https://api.deepseek.com/v1");
    config.getAi().getDeepseek().setTemperature(0.0);
    config.getAi().getDeepseek().setMaxTokens(1800);
    var provider = new DeepSeekService(config, json, new OutboundHttp(new NetworkProperties()));
    var router = new AiRouterService(List.of(provider), config);
    var dataset =
        json.readTree(
            Files.readString(Path.of(args.length > 0 ? args[0] : "evaluations/agent-cases.json")));
    var validator = new DagValidator(json);
    var results = new ArrayList<Map<String, Object>>();
    boolean passed = true;
    long totalInput = 0, totalOutput = 0;
    for (var sample : dataset.path("cases")) {
      long started = System.nanoTime();
      String system =
          "plan".equals(sample.path("kind").asText())
              ? com.personaos.orchestration.PlanningPrompt.system("[]")
              : sample.path("system").asText();
      var answer = router.chat(null, system, sample.path("input").asText());
      var row = new LinkedHashMap<String, Object>();
      row.put("id", sample.path("id").asText());
      row.put("route", answer.route());
      row.put("elapsedMs", (System.nanoTime() - started) / 1_000_000);
      row.put("inputTokens", answer.inputTokens());
      row.put("outputTokens", answer.outputTokens());
      row.put("response", answer.reply());
      var failures = new ArrayList<String>();
      if (!answer.success()) failures.add("MODEL_UNAVAILABLE");
      else
        try {
          if ("plan".equals(sample.path("kind").asText())) {
            var plan = validator.parse(answer.reply(), List.of());
            validator.validateGoal(plan, sample.path("input").asText());
            if (plan.nodes().size() != 3) failures.add("EXPECTED_THREE_STEPS");
            boolean window =
                plan.nodes().stream()
                    .anyMatch(
                        n ->
                            "collect_research".equals(n.input().get("action"))
                                && n.input().get("windowHours") instanceof Number h
                                && h.intValue() == sample.path("expectedWindowHours").asInt());
            if (!window) failures.add("WINDOW_CHANGED");
            if (plan.nodes().stream().noneMatch(n -> "save_report".equals(n.input().get("action"))))
              failures.add("REPORT_NOT_PERSISTED");
          } else {
            var report = json.readTree(answer.reply());
            if (!report.path("title").isTextual()
                || !report.path("summary").isTextual()
                || !report.path("actions").isArray()
                || report.path("actions").isEmpty()
                || report.path("actions").size() > 3) failures.add("INVALID_REPORT_SHAPE");
            for (var required : sample.path("requiredSummaryTerms"))
              if (!report.path("summary").asText().contains(required.asText()))
                failures.add("MISSING_EVIDENCE_" + required.asText());
            for (var forbidden : sample.path("forbiddenTerms"))
              if (answer.reply().contains(forbidden.asText())) failures.add("CONTRADICTS_EVIDENCE");
          }
        } catch (Exception error) {
          failures.add("STRUCTURE_OR_CONTRACT_REJECTED");
          row.put("validationReason", error.getMessage());
        }
      row.put("passed", failures.isEmpty());
      row.put("failures", failures);
      results.add(row);
      passed &= failures.isEmpty();
      totalInput += answer.inputTokens() == null ? 0 : answer.inputTokens();
      totalOutput += answer.outputTokens() == null ? 0 : answer.outputTokens();
      System.out.println(
          sample.path("id").asText()
              + ": "
              + (failures.isEmpty() ? "PASS" : String.join(",", failures)));
      if (!answer.success())
        break; // Do not repeatedly charge or probe a failed credential/account.
    }
    var report =
        Map.of(
            "passed",
            passed && results.size() == dataset.path("cases").size(),
            "datasetVersion",
            dataset.path("version").asText(),
            "model",
            config.getAi().getDeepseek().getModel(),
            "cases",
            results,
            "measuredInputTokens",
            totalInput,
            "measuredOutputTokens",
            totalOutput,
            "channel",
            "SIMULATED_NOT_SENT",
            "scope",
            "fixed deterministic checks; no claim of general model accuracy");
    Path output = Path.of(args.length > 1 ? args[1] : "target/evaluation/deepseek.json");
    Files.createDirectories(output.getParent());
    json.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    if (!Boolean.TRUE.equals(report.get("passed"))) System.exit(1);
  }
}
