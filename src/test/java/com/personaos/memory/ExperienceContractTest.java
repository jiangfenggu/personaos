package com.personaos.memory;

import static org.junit.jupiter.api.Assertions.*;

import com.personaos.orchestration.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 复用的程序必须与真实执行相同：安全拒绝不能伪装成悄悄改写过的新模板。 */
class ExperienceContractTest {
  private final ExperienceContract contract = new ExperienceContract();

  @Test
  void keepsPromptRouteWindowAndReferencesExactly() {
    var definition =
        new DagDefinition(
            2,
            List.of(
                new DagDefinition.Node(
                    "collect",
                    "INTERNAL",
                    List.of(),
                    Map.of("action", "collect_research", "windowHours", 72),
                    Map.of()),
                new DagDefinition.Node(
                    "analyze",
                    "AI_CALL",
                    List.of("collect"),
                    Map.of("systemPrompt", "只列出证据，不增加猜测。", "route", "DEEPSEEK_DEFAULT"),
                    Map.of("userMessage", "collect.summary")),
                new DagDefinition.Node(
                    "save",
                    "INTERNAL",
                    List.of("analyze"),
                    Map.of("action", "save_report"),
                    Map.of("reportText", "analyze.text"))));
    var result = contract.assess(definition, "生成复盘");
    assertTrue(result.reusable());
    assertEquals(contract.canonical(definition), result.persistedPath());
    assertTrue(result.persistedPath().contains("72"));
    assertFalse(result.persistedPath().contains("windowHours\":24"));
  }

  @Test
  void concreteMessageIsObservationNotAnInventedGoalTemplate() {
    var definition =
        new DagDefinition(
            2,
            List.of(
                new DagDefinition.Node(
                    "a",
                    "AI_CALL",
                    List.of(),
                    Map.of("systemPrompt", "保持语气", "userMessage", "给联系人Alice解释私有合同内容"),
                    Map.of())));
    var result = contract.assess(definition, "解释合同");
    assertFalse(result.reusable());
    assertFalse(result.persistedPath().contains("Alice"));
    assertFalse(result.persistedPath().contains("${goal}"));
  }

  @Test
  void rejectsSecretsAndConcreteToolsWithoutSavingTheirArguments() {
    var definition =
        new DagDefinition(
            2,
            List.of(
                new DagDefinition.Node(
                    "write",
                    "TOOL_CALL",
                    List.of(),
                    Map.of("toolName", "send", "arguments", Map.of("password", "private-value")),
                    Map.of())));
    var result = contract.assess(definition, "send report");
    assertFalse(result.reusable());
    assertFalse(result.persistedPath().contains("private-value"));
  }

  @Test
  void canonicalizationIgnoresMapOrderButPreservesParameterValues() {
    assertEquals(
        contract.canonical(Map.of("b", 2, "a", 1)), contract.canonical(Map.of("a", 1, "b", 2)));
    assertNotEquals(
        contract.canonical(Map.of("windowHours", 24)),
        contract.canonical(Map.of("windowHours", 72)));
  }
}
