package com.personaos.orchestration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.agent.TaskRunContext;
import com.personaos.ai.*;
import com.personaos.mcp.McpToolService;
import com.personaos.memory.ExecutionLearningService;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.runtime.*;
import com.personaos.security.tool.ToolRiskPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;

class DagPlanEngineTest {
  @Test
  void invalidModelPlanGetsOneCorrectionAndReturnsFailureInsteadOfWorkerRetry() {
    var json = new ObjectMapper();
    var ai = mock(AiRouterService.class);
    var tools = mock(McpToolService.class);
    when(tools.listTools()).thenReturn(List.of());
    when(ai.chat(isNull(), anyString(), anyString()))
        .thenReturn(AiChatResult.ok("not-json", "test"));
    var store = mock(PlanV2Store.class);
    var plan = new java.util.HashMap<String, Object>();
    plan.put("id", 1L);
    plan.put("status", "ACTIVE");
    when(store.find("task")).thenReturn(plan);
    when(store.prepare(any(), anyString(), anyString())).thenReturn(plan);
    when(store.beginPlanning(any(), eq(1L)))
        .thenReturn(
            new PlanV2Store.Attempt("first", 1000), new PlanV2Store.Attempt("second", 1000), null);
    doAnswer(
            call -> {
              plan.put("planning_response", ((AiChatResult) call.getArgument(3)).reply());
              return null;
            })
        .when(store)
        .finishPlanning(any(), eq(1L), anyString(), any());
    var engine =
        new DagPlanEngine(
            store,
            new DagValidator(json),
            ai,
            tools,
            mock(ToolRiskPolicy.class),
            mock(OwnerIdentityService.class),
            mock(ExecutionLearningService.class),
            json,
            List.of());
    try {
      var result =
          engine.run(
              new TaskRunContext(
                  "task", TaskTypes.GOAL_EXECUTION, "{\"goal\":\"make a report\"}", 0, "lease"));
      assertEquals(TaskStatus.FAILED, result.status());
      verify(ai, times(2)).chat(isNull(), anyString(), anyString());
    } finally {
      engine.close();
    }
  }

  @Test
  void missingUpstreamFieldCannotSilentlyBecomeAnEmptyInput() {
    var node =
        new DagDefinition.Node(
            "save",
            "INTERNAL",
            List.of("analyze"),
            java.util.Map.of("action", "save_report"),
            java.util.Map.of("reportText", "analyze.text"));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            DagPlanEngine.resolve(
                node, java.util.Map.of("analyze", java.util.Map.of("wrong", "field")), "goal"));
  }
}
