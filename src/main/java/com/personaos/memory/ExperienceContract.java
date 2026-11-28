package com.personaos.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.personaos.orchestration.DagDefinition;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 经验是“执行过的模板”，不是采集器新编写的另一份程序。
 *
 * <p>可复用定义保持节点、提示词、参数、引用全部不变。业务文本必须来自本次目标占位符或依赖输出， 不能把上次的固定 userMessage/reportText
 * 当下次输入。具体工具参数、疑似凭据及无法证明参数化的 输入仅保存无原文观察摘要，原执行细节仍在受管理权限保护的计划中。人工批准也不能跳过此契约。
 */
@Component
public class ExperienceContract {
  public static final int VERSION = 2;
  private static final Pattern SECRET =
      Pattern.compile(
          "(?i)(sk-[a-z0-9]{12,}|bearer\\s+[a-z0-9._-]{8,}|(?:api[_-]?key|password|secret|access[_-]?token)\\s*[:=]\\s*\\S+|-----BEGIN.*PRIVATE"
              + " KEY)");
  private final ObjectMapper json =
      new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

  public Assessment assess(DagDefinition definition, String goal) {
    String original = canonical(definition);
    String reason = null;
    if (SECRET.matcher(original).find() || (goal != null && SECRET.matcher(goal).find()))
      reason = "SENSITIVE_LITERAL";
    if (reason == null)
      for (var node : definition.nodes()) {
        var input = node.input();
        var refs = node.inputRefs();
        if ("TOOL_CALL".equals(node.type())) {
          reason = "TOOL_ARGUMENTS_REQUIRE_EXPLICIT_PARAMETER_CONTRACT";
          break;
        }
        if ("AI_CALL".equals(node.type())) {
          if (!Set.of("systemPrompt", "userMessage", "route").containsAll(input.keySet())
              || !Set.of("userMessage").containsAll(refs.keySet())) {
            reason = "UNSUPPORTED_AI_TEMPLATE_INPUT";
            break;
          }
          Object prompt = input.get("systemPrompt");
          if (!(prompt instanceof String)
              || goal != null && !goal.isBlank() && ((String) prompt).contains(goal)) {
            reason = "GOAL_EMBEDDED_IN_PROMPT";
            break;
          }
          if (input.containsKey("userMessage") && !"${goal}".equals(input.get("userMessage"))) {
            reason = "LITERAL_USER_MESSAGE";
            break;
          }
          if (!input.containsKey("userMessage") && !refs.containsKey("userMessage")) {
            reason = "MISSING_PARAMETERIZED_MESSAGE";
            break;
          }
        } else if ("INTERNAL".equals(node.type())) {
          String action = Objects.toString(input.get("action"), "");
          if (Set.of("daily_review", "collect_research").contains(action)) {
            if (!Set.of("action", "windowHours").containsAll(input.keySet()) || !refs.isEmpty()) {
              reason = "UNSUPPORTED_RESEARCH_PARAMETERS";
              break;
            }
            Object hours = input.get("windowHours");
            if (hours != null
                && (!(hours instanceof Number n)
                    || n.doubleValue() != n.intValue()
                    || n.intValue() < 1
                    || n.intValue() > 720)) {
              reason = "INVALID_WINDOW";
              break;
            }
          } else if ("save_report".equals(action)) {
            if (!Set.of("action").containsAll(input.keySet())
                || !refs.keySet().equals(Set.of("reportText"))) {
              reason = "LITERAL_REPORT";
              break;
            }
          } else {
            reason = "UNKNOWN_INTERNAL_ACTION";
            break;
          }
        } else if ("APPROVAL_GATE".equals(node.type())) {
          if (!input.isEmpty() || !refs.isEmpty()) {
            reason = "UNPARAMETERIZED_APPROVAL_DATA";
            break;
          }
        } else {
          reason = "UNKNOWN_RUNNER";
          break;
        }
      }
    if (reason == null) return new Assessment(true, original, "EXACT_EXECUTED_TEMPLATE");
    // Never silently manufacture an executable replacement for a private or unsupported template.
    var nodes =
        definition.nodes().stream()
            .map(n -> Map.of("key", n.key(), "type", n.type(), "dependsOn", n.dependsOn()))
            .toList();
    return new Assessment(
        false,
        canonical(Map.of("observationOnly", true, "nodes", nodes, "reason", reason)),
        reason);
  }

  /** Object properties sort recursively while arrays retain execution order. */
  public String canonical(Object value) {
    try {
      Object ordinary = json.convertValue(value, Object.class);
      return json.writeValueAsString(ordinary);
    } catch (Exception e) {
      throw new IllegalArgumentException("cannot serialize experience contract", e);
    }
  }

  public boolean containsSecret(String value) {
    return value != null && SECRET.matcher(value).find();
  }

  public record Assessment(boolean reusable, String persistedPath, String reason) {}
}
