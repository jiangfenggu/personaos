package com.personaos.orchestration;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.infra.ApiProblemException;
import com.personaos.mcp.McpTool;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 不测实现细节，验证模型无法提交环、未授权工具或不合法的工具参数。 */
class DagValidatorTest {
  private final DagValidator validator = new DagValidator(new ObjectMapper());

  private DagDefinition.Node node(String key, List<String> deps) {
    return new DagDefinition.Node(key, "AI_CALL", deps, Map.of("userMessage", "x"), Map.of());
  }

  @Test
  void ordersBranchAndJoinWithoutChangingInputOrder() {
    var dag =
        new DagDefinition(
            2,
            List.of(
                node("join", List.of("a", "b")),
                node("a", List.of("root")),
                node("root", List.of()),
                node("b", List.of("root"))));
    validator.validate(dag, List.of());
    assertEquals(
        List.of("root", "b", "a", "join"),
        validator.ordered(dag).stream().map(DagDefinition.Node::key).toList());
  }

  @Test
  void rejectsCycleAndMissingDependencies() {
    assertThrows(
        ApiProblemException.class,
        () ->
            validator.validate(
                new DagDefinition(2, List.of(node("a", List.of("b")), node("b", List.of("a")))),
                List.of()));
    assertThrows(
        ApiProblemException.class,
        () ->
            validator.validate(
                new DagDefinition(2, List.of(node("a", List.of("missing")))), List.of()));
  }

  @Test
  void rejectsUnknownToolsAndSchemaMismatch() {
    var tool =
        new McpTool(
            "lookup",
            "read",
            "test",
            "{\"type\":\"object\",\"required\":[\"id\"],\"properties\":{\"id\":{\"type\":\"integer\",\"minimum\":1}},\"additionalProperties\":false}");
    var node =
        new DagDefinition.Node(
            "tool",
            "TOOL_CALL",
            List.of(),
            Map.of("toolName", "lookup", "arguments", Map.of("id", "wrong")),
            Map.of());
    assertThrows(
        ApiProblemException.class,
        () -> validator.validate(new DagDefinition(2, List.of(node)), List.of()));
    assertThrows(
        ApiProblemException.class,
        () -> validator.validate(new DagDefinition(2, List.of(node)), List.of(tool)));
    validator.validateArguments(tool, Map.of("id", 3));
  }

  @Test
  void requiresExplicitDependencyForOutputReference() {
    var bad =
        new DagDefinition.Node(
            "b", "AI_CALL", List.of(), Map.of(), Map.of("userMessage", "a.text"));
    assertThrows(
        ApiProblemException.class,
        () ->
            validator.validate(
                new DagDefinition(2, List.of(node("a", List.of()), bad)), List.of()));
  }

  @Test
  void researchTemplateIsARealThreeStepFlow() {
    var research = DagPlanEngine.research();
    validator.validate(research, List.of());
    assertEquals("save_report", research.nodes().get(2).input().get("action"));
    assertEquals("analyze.text", research.nodes().get(2).inputRefs().get("reportText"));
  }

  @Test
  void explicitWindowCannotBeChangedByModelOrExperience() {
    assertThrows(
        ApiProblemException.class,
        () -> validator.validateGoal(DagPlanEngine.research(), "生成最近72小时运行报告"));
    validator.validateGoal(DagPlanEngine.research(), "生成最近24小时运行报告");
  }
}
