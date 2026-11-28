package com.personaos.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.personaos.agent.*;
import com.personaos.approval.model.DraftMessage;
import com.personaos.approval.risk.RiskReviewService;
import com.personaos.content.*;
import com.personaos.infra.ApiProblemException;
import com.personaos.social.SocialWriteStore;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

/** 真数据库验证业务对象去重和审核事务；mock 不能证明唯一约束、行锁或跨表回滚。 */
@org.springframework.test.annotation.DirtiesContext(
    classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    properties = {
      "spring.task.scheduling.enabled=false",
      "personaos.runtime.worker.enabled=false",
      "personaos.runtime.dispatcher.enabled=false",
      "personaos.mcp.enabled=false"
    })
class BusinessRecoveryPostgresIntegrationTest {
  @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
  @Autowired com.personaos.orchestration.PlanBudgetStore budgets;
  @Autowired com.personaos.mcp.PendingToolCallMapper pendingTools;
  @Autowired TaskQueue queue;
  @Autowired com.personaos.runtime.controller.TaskPageController taskPages;
  @Autowired com.personaos.config.AdminProperties adminProperties;

  @Container
  static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", postgres::getJdbcUrl);
    r.add("spring.datasource.username", postgres::getUsername);
    r.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired TaskSnapshotStore snapshots;
  @Autowired TaskResultCommitter committer;
  @Autowired RiskReviewService risks;
  @Autowired SocialWriteStore social;
  @Autowired ContentWriteStore content;
  @Autowired JdbcTemplate jdbc;
  @Autowired com.personaos.orchestration.PlanV2Store plans;
  @Autowired com.personaos.orchestration.DagPlanEngine engine;
  @Autowired com.personaos.memory.ExecutionLearningService learning;
  @Autowired com.personaos.research.ProactiveSuggestionStore suggestions;
  @Autowired com.personaos.memory.graph.KnowledgeGraphService graph;
  @Autowired com.personaos.mcp.ToolApprovalStore toolApprovals;
  @org.springframework.boot.test.mock.mockito.MockBean com.personaos.ai.AiRouterService ai;

  private TaskMessage task(String type) {
    String id = UUID.randomUUID().toString(),
        payload = "{\"channel\":\"WECHAT\",\"fromId\":\"friend\",\"content\":\"付款\"}";
    snapshots.save(
        TaskState.builder()
            .taskId(id)
            .taskType(type)
            .status(TaskStatus.QUEUED)
            .currentStep(TaskStep.QUEUED)
            .payload(payload)
            .priority(3)
            .retryCount(0)
            .createdAt(LocalDateTime.now())
            .updatedAt(LocalDateTime.now())
            .build());
    snapshots.markReady(id, "test");
    snapshots.tryClaim(id, "test-lease", Duration.ofMinutes(2)).orElseThrow();
    return TaskMessage.builder()
        .taskId(id)
        .taskType(type)
        .payload(payload)
        .retryCount(0)
        .priority(3)
        .build();
  }

  @Test
  void reviewAndSuspensionCommitTogetherAndApprovalCannotAuthorizeSending() {
    var task = task(TaskTypes.SOCIAL_REPLY);
    assertTrue(
        committer.commit(
            task, AgentRunResult.suspended(TaskStep.RISK_REVIEW, "financial"), "test-lease"));
    var row = jdbc.queryForMap("SELECT * FROM risk_review WHERE task_id=?", task.getTaskId());
    long id = ((Number) row.get("id")).longValue();
    risks.decide(id, 1, "APPROVED", "checked");
    assertEquals(TaskStatus.READY, snapshots.load(task.getTaskId()).getStatus());
    assertTrue(risks.approved(TaskRunContext.from(task, "test-lease")));
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT count(*) FROM draft_message WHERE task_id=?", Integer.class, task.getTaskId()));
    risks.decide(id, 1, "APPROVED", "retry");
    assertThrows(ApiProblemException.class, () -> risks.decide(id, 2, "REJECTED", "opposite"));
    task.setPayload("{\"content\":\"different\"}");
    assertFalse(risks.approved(TaskRunContext.from(task, "test-lease")));
  }

  @Test
  void expiredWorkerCannotCreateReviewOrDraft() {
    var task = task(TaskTypes.SOCIAL_REPLY);
    jdbc.update(
        "UPDATE task_snapshot SET lease_expires_at=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE"
            + " task_id=?",
        task.getTaskId());
    assertThrows(
        IllegalStateException.class,
        () ->
            committer.commit(
                task, AgentRunResult.suspended(TaskStep.RISK_REVIEW, "risk"), "test-lease"));
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT count(*) FROM risk_review WHERE task_id=?", Integer.class, task.getTaskId()));
    assertThrows(
        IllegalStateException.class,
        () -> social.saveDraft(TaskRunContext.from(task, "test-lease"), draft()));
  }

  @Test
  void retryReusesOneDraftAndOneNotification() {
    var task = task(TaskTypes.SOCIAL_REPLY);
    var context = TaskRunContext.from(task, "test-lease");
    var first = social.saveDraft(context, draft());
    var second = social.saveDraft(context, draft());
    assertEquals(first.getDraftId(), second.getDraftId());
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT count(*) FROM draft_notification WHERE draft_id=?",
            Integer.class,
            first.getDraftId()));
  }

  @Test
  void scriptAndCheckpointAreCommittedOnce() {
    var task = task(TaskTypes.CONTENT_PRODUCTION);
    var context = TaskRunContext.from(task, "test-lease");
    var first = content.saveScript(context, piece());
    var second = content.saveScript(context, piece());
    assertEquals(first.getId(), second.getId());
    assertEquals(
        first.getId().toString(),
        jdbc.queryForObject(
            "SELECT payload->>'contentPieceId' FROM task_checkpoint WHERE task_id=? AND"
                + " step_key='SCRIPT_GENERATED'",
            String.class,
            task.getTaskId()));
  }

  @Test
  void staleWaitingStateCannotOverwriteResolvedContentCheckpoint() {
    var task = task(TaskTypes.CONTENT_PRODUCTION);
    var context = TaskRunContext.from(task, "test-lease");
    var piece = content.saveScript(context, piece());
    piece.setStatus(ContentPipelineService.STATUS_VIDEO_REQUESTED);
    content.saveStage(
        context,
        piece,
        ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED,
        "DONE",
        Map.of("contentPieceId", piece.getId()),
        null);
    piece.setStatus(ContentPipelineService.STATUS_VIDEO_PENDING_APPROVAL);
    content.saveStage(
        context,
        piece,
        ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED,
        "SUSPENDED",
        Map.of("contentPieceId", piece.getId()),
        null);
    assertEquals(
        "DONE",
        jdbc.queryForObject(
            "SELECT status FROM task_checkpoint WHERE task_id=? AND step_key=?",
            String.class,
            task.getTaskId(),
            ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED));
    assertEquals(
        ContentPipelineService.STATUS_VIDEO_REQUESTED,
        jdbc.queryForObject(
            "SELECT status FROM content_piece WHERE id=?", String.class, piece.getId()));
  }

  @Test
  void threeStepResearchProducesReportAndApprovedExperienceIsReused() {
    org.mockito.Mockito.when(
            ai.chat(
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(
            com.personaos.ai.AiChatResult.ok(
                "{\"title\":\"复盘\",\"summary\":\"运行稳定\",\"actions\":[\"检查未知结果\"]}", "test"));
    var first = task(TaskTypes.RESEARCH_PIPELINE);
    var result = engine.run(TaskRunContext.from(first, "test-lease"));
    assertEquals(TaskStatus.DONE, result.status());
    var plan = plans.find(first.getTaskId());
    long planId = ((Number) plan.get("id")).longValue();
    assertEquals(3, plans.steps(planId).size());
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT count(*) FROM plan_report WHERE plan_id=?", Integer.class, planId));
    learning.collect(planId);
    learning.collect(planId);
    var experience =
        learning.list("default-owner", null, 50).stream()
            .filter(row -> TaskTypes.RESEARCH_PIPELINE.equals(row.get("task_type")))
            .findFirst()
            .orElseThrow();
    assertEquals(1L, ((Number) experience.get("success_count")).longValue());
    assertNull(experience.get("token_used"));
    learning.confirm(
        "default-owner",
        ((Number) experience.get("id")).longValue(),
        ((Number) experience.get("version")).longValue(),
        true);
    var next = task(TaskTypes.RESEARCH_PIPELINE);
    assertEquals(TaskStatus.DONE, engine.run(TaskRunContext.from(next, "test-lease")).status());
    assertEquals("PROCEDURAL_MEMORY", plans.find(next.getTaskId()).get("plan_source"));
  }

  @Test
  void approvalBeforeTaskSuspensionIsRecoveredWithoutGrantingToolPermission() {
    var task = task(TaskTypes.GOAL_EXECUTION);
    var context = TaskRunContext.from(task, "test-lease");
    var plan =
        plans.create(
            context,
            "default-owner",
            "goal",
            com.personaos.orchestration.DagPlanEngine.research(),
            "AI",
            null,
            "test",
            true);
    long planId = ((Number) plan.get("id")).longValue();
    long approval =
        jdbc.queryForObject("SELECT id FROM plan_approval WHERE plan_id=?", Long.class, planId);
    plans.decide(approval, 1, "APPROVED", "reviewed"); // event arrives while the task is RUNNING
    committer.commit(
        task, AgentRunResult.suspended(TaskStep.PLAN_REVIEW, "plan awaiting review"), "test-lease");
    plans.reconcile(task.getTaskId());
    assertEquals(TaskStatus.READY, snapshots.load(task.getTaskId()).getStatus());
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT count(*) FROM pending_tool_call WHERE task_id=?",
            Integer.class,
            task.getTaskId()));
  }

  @Test
  void activeBudgetSurvivesCrashAndLateAttemptCannotCommit() {
    var task = task(TaskTypes.RESEARCH_PIPELINE);
    var context = TaskRunContext.from(task, "test-lease");
    var plan =
        plans.create(
            context,
            "default-owner",
            "goal",
            com.personaos.orchestration.DagPlanEngine.research(),
            "STATIC",
            null,
            "test",
            false);
    long id = ((Number) plan.get("id")).longValue(), step = plans.steps(id).get(0).getId();
    jdbc.update("UPDATE task_plan SET budget_ms=100 WHERE id=?", id);
    var attempt = plans.begin(context, id, step);
    jdbc.update(
        "UPDATE task_plan_step SET attempt_started_at=CURRENT_TIMESTAMP-INTERVAL '10"
            + " minutes',attempt_deadline=CURRENT_TIMESTAMP WHERE id=?",
        step);
    jdbc.update(
        "UPDATE plan_execution_attempt SET started_at=clock_timestamp()-interval '1"
            + " second',deadline=clock_timestamp()-interval '1 millisecond' WHERE token=?",
        attempt.token());
    assertNull(plans.begin(context, id, step));
    assertEquals("FAILED", plans.find(task.getTaskId()).get("status"));
    assertThrows(
        RuntimeException.class,
        () ->
            plans.finish(
                context,
                id,
                step,
                attempt.token(),
                com.personaos.orchestration.StepRunner.StepResult.done(Map.of("x", 1))));
  }

  @Test
  void acceptingSuggestionIsAtomicAndDuplicateAcceptanceReturnsSameTask() {
    suggestions.propose(
        "CONTACT_REMINDER",
        UUID.randomUUID().toString(),
        "test",
        "prepare report",
        Map.of("reason", "test"));
    var suggestion = suggestions.list(null, 50).get(0);
    long id = ((Number) suggestion.get("id")).longValue();
    var first = suggestions.decide(id, 1, "ACCEPTED");
    var second = suggestions.decide(id, 1, "ACCEPTED");
    assertEquals(first.get("task_id"), second.get("task_id"));
    assertEquals(
        TaskStatus.READY, snapshots.load(String.valueOf(first.get("task_id"))).getStatus());
  }

  @Test
  void graphOnlyProjectsConfirmedFactsAndRetainsEvidence() {
    String subject = "graph-" + UUID.randomUUID();
    jdbc.update(
        "INSERT INTO"
            + " memory_item(owner_id,subject_type,subject_id,memory_type,content,status,attributes_json)"
            + " VALUES"
            + " ('default-owner','CONTACT',?,'FACT','已确认事实','ACTIVE','{\"ownerConfirmed\":true}'::jsonb)",
        subject);
    jdbc.update(
        "INSERT INTO memory_item(owner_id,subject_type,subject_id,memory_type,content,status)"
            + " VALUES ('default-owner','CONTACT',?,'FACT','未经确认推断','ACTIVE')",
        subject);
    graph.refresh();
    var result = graph.graph("CONTACT", subject, 50);
    assertEquals(1, ((java.util.List<?>) result.get("relations")).size());
    assertTrue(result.toString().contains("已确认事实"));
    assertFalse(result.toString().contains("未经确认推断"));
  }

  @Test
  void terminatedPlanCannotApproveAnOrphanedToolCall() {
    var task = task(TaskTypes.GOAL_EXECUTION);
    var context = TaskRunContext.from(task, "test-lease");
    var definition =
        new com.personaos.orchestration.DagDefinition(
            2,
            List.of(
                new com.personaos.orchestration.DagDefinition.Node(
                    "write",
                    "TOOL_CALL",
                    List.of(),
                    Map.of("toolName", "content_publish", "arguments", Map.of()),
                    Map.of())));
    var plan =
        plans.create(context, "default-owner", "test", definition, "AI", null, "test", false);
    long planId = ((Number) plan.get("id")).longValue();
    var step = plans.steps(planId).get(0);
    plans.begin(context, planId, step.getId());
    var pending =
        com.personaos.mcp.PendingToolCall.builder()
            .toolName("content_publish")
            .argumentsJson("{}")
            .taskId(task.getTaskId())
            .agentName("plan-step:" + step.getId())
            .risk("L3_EXTERNAL_WRITE")
            .requestKey(UUID.randomUUID().toString())
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();
    var approval = toolApprovals.request(pending).pending();
    plans.terminal(context, planId, false, "cancelled before approval");
    assertFalse(
        toolApprovals.reserve(
            approval.getId(), UUID.randomUUID().toString(), LocalDateTime.now().plusMinutes(2)));
  }

  private DraftMessage draft() {
    return DraftMessage.builder()
        .draftId(UUID.randomUUID().toString())
        .channel("WECHAT")
        .toId("friend")
        .draftContent("reply")
        .status("PENDING")
        .createdAt(LocalDateTime.now())
        .expiresAt(LocalDateTime.now().plusHours(1))
        .build();
  }

  @Test
  void planningTimeUsageAndRetryLimitSurviveWorkerRestart() {
    var task = task(TaskTypes.GOAL_EXECUTION);
    var context = TaskRunContext.from(task, "test-lease");
    long id =
        ((Number) plans.prepare(context, "default-owner", "planning budget").get("id")).longValue();
    var first = plans.beginPlanning(context, id);
    jdbc.update(
        "UPDATE plan_execution_attempt SET started_at=clock_timestamp()-interval '2 seconds' WHERE"
            + " token=?",
        first.token());
    plans.finishPlanning(
        context,
        id,
        first.token(),
        new com.personaos.ai.AiChatResult("invalid-json", "test", true, 11L, 7L));
    long charged = ((Number) plans.find(task.getTaskId()).get("active_ms")).longValue();
    assertTrue(charged >= 1900);
    var second = plans.beginPlanning(context, id);
    assertNotNull(second);
    plans.finishPlanning(
        context, id, second.token(), com.personaos.ai.AiChatResult.failure("interrupted", "test"));
    assertNull(plans.beginPlanning(context, id));
    var summary = budgets.summary(id);
    assertEquals(11L, ((Number) summary.get("measured_input_tokens")).longValue());
    assertEquals(1L, ((Number) summary.get("unknown_model_calls")).longValue());
  }

  @Test
  void toolWaitDoesNotConsumeTimeButActualApprovedCallConsumesSharedBudgetOnce() {
    var task = task(TaskTypes.GOAL_EXECUTION);
    var context = TaskRunContext.from(task, "test-lease");
    var def =
        new com.personaos.orchestration.DagDefinition(
            2,
            List.of(
                new com.personaos.orchestration.DagDefinition.Node(
                    "write",
                    "TOOL_CALL",
                    List.of(),
                    Map.of("toolName", "write", "arguments", Map.of()),
                    Map.of())));
    long plan =
        ((Number)
                plans
                    .create(context, "default-owner", "budget", def, "AI", null, "test", false)
                    .get("id"))
            .longValue();
    var step = plans.steps(plan).get(0);
    var attempt = plans.begin(context, plan, step.getId());
    var pending =
        com.personaos.mcp.PendingToolCall.builder()
            .toolName("write")
            .argumentsJson("{}")
            .taskId(task.getTaskId())
            .agentName("plan-step:" + step.getId())
            .risk("L3_EXTERNAL_WRITE")
            .requestKey(UUID.randomUUID().toString())
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();
    long pendingId =
        toolApprovals
            .requestClaimed(pending, context, step.getId(), attempt.token())
            .pending()
            .getId();
    plans.finish(
        context,
        plan,
        step.getId(),
        attempt.token(),
        com.personaos.orchestration.StepRunner.StepResult.suspend("mcp:" + pendingId, "review"));
    committer.commit(
        task, AgentRunResult.suspended(TaskStep.AWAITING_APPROVAL, "tool review"), "test-lease");
    long before = ((Number) plans.find(task.getTaskId()).get("active_ms")).longValue();
    jdbc.update(
        "UPDATE task_plan_step SET updated_at=CURRENT_TIMESTAMP-interval '2 days' WHERE id=?",
        step.getId());
    assertEquals(before, ((Number) plans.find(task.getTaskId()).get("active_ms")).longValue());
    String token = UUID.randomUUID().toString();
    assertTrue(toolApprovals.reserve(pendingId, token, LocalDateTime.now().plusMinutes(2)));
    assertTrue(toolApprovals.begin(pendingId, token, LocalDateTime.now().plusMinutes(2)));
    assertTrue(toolApprovals.executionTimeout(pendingId, token) > 0);
    jdbc.update(
        "UPDATE plan_execution_attempt SET started_at=clock_timestamp()-interval '3 seconds' WHERE"
            + " token=?",
        token);
    assertTrue(toolApprovals.settle(pendingId, token, "EXECUTING", "EXECUTED", "done", "test"));
    long after = ((Number) plans.find(task.getTaskId()).get("active_ms")).longValue();
    assertTrue(after >= before + 2900);
    assertFalse(toolApprovals.settle(pendingId, token, "EXECUTING", "EXECUTED", "again", "test"));
    assertEquals(after, ((Number) plans.find(task.getTaskId()).get("active_ms")).longValue());
    plans.reconcile(task.getTaskId());
    assertEquals(TaskStatus.READY, snapshots.load(task.getTaskId()).getStatus());
  }

  @Test
  void exhaustedBudgetRefusesApprovedToolBeforeDispatch() {
    var task = task(TaskTypes.GOAL_EXECUTION);
    var context = TaskRunContext.from(task, "test-lease");
    var def =
        new com.personaos.orchestration.DagDefinition(
            2,
            List.of(
                new com.personaos.orchestration.DagDefinition.Node(
                    "write",
                    "TOOL_CALL",
                    List.of(),
                    Map.of("toolName", "write", "arguments", Map.of()),
                    Map.of())));
    long id =
        ((Number)
                plans
                    .create(
                        context,
                        "default-owner",
                        "budget exhausted",
                        def,
                        "AI",
                        null,
                        "test",
                        false)
                    .get("id"))
            .longValue();
    var step = plans.steps(id).get(0);
    var attempt = plans.begin(context, id, step.getId());
    var pending =
        com.personaos.mcp.PendingToolCall.builder()
            .toolName("write")
            .argumentsJson("{}")
            .taskId(task.getTaskId())
            .agentName("plan-step:" + step.getId())
            .risk("L3_EXTERNAL_WRITE")
            .requestKey(UUID.randomUUID().toString())
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();
    long pendingId =
        toolApprovals
            .requestClaimed(pending, context, step.getId(), attempt.token())
            .pending()
            .getId();
    plans.finish(
        context,
        id,
        step.getId(),
        attempt.token(),
        com.personaos.orchestration.StepRunner.StepResult.suspend("mcp:" + pendingId, "review"));
    String token = UUID.randomUUID().toString();
    assertTrue(toolApprovals.reserve(pendingId, token, LocalDateTime.now().plusMinutes(2)));
    jdbc.update("UPDATE task_plan SET active_ms=budget_ms WHERE id=?", id);
    assertFalse(toolApprovals.begin(pendingId, token, LocalDateTime.now().plusMinutes(2)));
    assertEquals("FAILED", pendingTools.selectById(pendingId).getStatus());
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT count(*) FROM plan_execution_attempt WHERE plan_id=? AND phase='TOOL'",
            Integer.class,
            id));
  }

  @Test
  void interruptedToolSettlesBudgetOnceAndNeverBecomesAutomaticallyRetryable() {
    var task = task(TaskTypes.GOAL_EXECUTION);
    var context = TaskRunContext.from(task, "test-lease");
    var definition =
        new com.personaos.orchestration.DagDefinition(
            2,
            List.of(
                new com.personaos.orchestration.DagDefinition.Node(
                    "write",
                    "TOOL_CALL",
                    List.of(),
                    Map.of("toolName", "write", "arguments", Map.of()),
                    Map.of())));
    long plan =
        ((Number)
                plans
                    .create(
                        context,
                        "default-owner",
                        "tool timeout",
                        definition,
                        "AI",
                        null,
                        "test",
                        false)
                    .get("id"))
            .longValue();
    var step = plans.steps(plan).get(0);
    var attempt = plans.begin(context, plan, step.getId());
    var pending =
        com.personaos.mcp.PendingToolCall.builder()
            .toolName("write")
            .argumentsJson("{}")
            .taskId(task.getTaskId())
            .agentName("plan-step:" + step.getId())
            .risk("L3_EXTERNAL_WRITE")
            .requestKey(UUID.randomUUID().toString())
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();
    long id =
        toolApprovals
            .requestClaimed(pending, context, step.getId(), attempt.token())
            .pending()
            .getId();
    plans.finish(
        context,
        plan,
        step.getId(),
        attempt.token(),
        com.personaos.orchestration.StepRunner.StepResult.suspend("mcp:" + id, "wait"));
    String token = UUID.randomUUID().toString();
    assertTrue(toolApprovals.reserve(id, token, LocalDateTime.now().plusMinutes(1)));
    assertTrue(toolApprovals.begin(id, token, LocalDateTime.now().plusMinutes(1)));
    jdbc.update(
        "UPDATE pending_tool_call SET execution_deadline=? WHERE id=?",
        LocalDateTime.now().minusSeconds(1),
        id);
    jdbc.update(
        "UPDATE plan_execution_attempt SET started_at=clock_timestamp()-interval '1"
            + " minute',deadline=clock_timestamp()-interval '1 second' WHERE token=?",
        token);
    assertTrue(toolApprovals.expire(pendingTools.selectById(id)));
    long charged = ((Number) plans.find(task.getTaskId()).get("active_ms")).longValue();
    assertTrue(charged >= 45000);
    assertEquals("UNCERTAIN", pendingTools.selectById(id).getStatus());
    assertFalse(
        toolApprovals.settle(id, token, "EXECUTING", "EXECUTED", "late success", "late callback"));
    assertEquals(charged, ((Number) plans.find(task.getTaskId()).get("active_ms")).longValue());
    assertTrue(
        toolApprovals.settle(
            id, token, "UNCERTAIN", "EXECUTED", "verified remotely", "owner reconciliation"));
    assertEquals(charged, ((Number) plans.find(task.getTaskId()).get("active_ms")).longValue());
  }

  @Test
  void learnedPathRetainsExecutedPromptAndWindowAndSeparatesGoals() {
    String goal = "semantics-" + UUID.randomUUID();
    var original =
        new com.personaos.orchestration.DagDefinition(
            2,
            List.of(
                new com.personaos.orchestration.DagDefinition.Node(
                    "collect",
                    "INTERNAL",
                    List.of(),
                    Map.of("action", "daily_review", "windowHours", 72),
                    Map.of()),
                new com.personaos.orchestration.DagDefinition.Node(
                    "analyze",
                    "AI_CALL",
                    List.of("collect"),
                    Map.of("systemPrompt", "精确保留这个提示词", "route", "DEEPSEEK_DEFAULT"),
                    Map.of("userMessage", "collect.summary")),
                new com.personaos.orchestration.DagDefinition.Node(
                    "save",
                    "INTERNAL",
                    List.of("analyze"),
                    Map.of("action", "save_report"),
                    Map.of("reportText", "analyze.text"))));
    for (String current : List.of(goal, goal + " second")) {
      var task = task(TaskTypes.GOAL_EXECUTION);
      var context = TaskRunContext.from(task, "test-lease");
      long id =
          ((Number)
                  plans
                      .create(
                          context, "default-owner", current, original, "AI", null, "test", false)
                      .get("id"))
              .longValue();
      for (var step : plans.steps(id)) {
        var attempt = plans.begin(context, id, step.getId());
        plans.finish(
            context,
            id,
            step.getId(),
            attempt.token(),
            com.personaos.orchestration.StepRunner.StepResult.done(
                Map.of("text", "result", "inputTokens", 10, "outputTokens", 5)));
      }
      plans.terminal(context, id, true, "test");
      learning.collect(id);
      learning.collect(id);
    }
    var rows =
        jdbc.queryForList(
            "SELECT * FROM procedural_memory WHERE task_goal_summary IN (?,?)",
            goal,
            goal + " second");
    assertEquals(2, rows.size());
    var row =
        rows.stream()
            .filter(x -> goal.equals(x.get("task_goal_summary")))
            .findFirst()
            .orElseThrow();
    assertEquals(1L, ((Number) row.get("success_count")).longValue());
    learning.confirm(
        "default-owner",
        ((Number) row.get("id")).longValue(),
        ((Number) row.get("version")).longValue(),
        true);
    var recommended =
        learning.recommend("default-owner", TaskTypes.GOAL_EXECUTION, goal, List.of());
    assertNotNull(recommended);
    assertEquals(original, recommended.definition());
  }

  @Test
  void concurrentReservationsNeverPromiseMoreThanRemainingBudget() throws Exception {
    var task = task(TaskTypes.GOAL_EXECUTION);
    var context = TaskRunContext.from(task, "test-lease");
    long id =
        ((Number) plans.prepare(context, "default-owner", "concurrency").get("id")).longValue();
    jdbc.update("UPDATE task_plan SET budget_ms=100 WHERE id=?", id);
    var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
    var start = new java.util.concurrent.CountDownLatch(1);
    try {
      var jobs =
          new ArrayList<
              java.util.concurrent.Future<
                  com.personaos.orchestration.PlanBudgetStore.Reservation>>();
      for (int i = 0; i < 2; i++) {
        String operation = "step-" + i;
        jobs.add(
            pool.submit(
                () -> {
                  start.await();
                  return new org.springframework.transaction.support.TransactionTemplate(
                          transactionManager)
                      .execute(
                          tx -> {
                            snapshots.lockForBusiness(task.getTaskId());
                            return budgets.reserve(
                                id, "STEP", operation, UUID.randomUUID().toString(), 80, false);
                          });
                }));
      }
      start.countDown();
      long total = 0;
      for (var job : jobs) {
        var result = job.get(5, java.util.concurrent.TimeUnit.SECONDS);
        if (result != null) total += result.reservedMs();
      }
      assertEquals(100, total);
      assertEquals(
          100,
          jdbc.queryForObject(
              "SELECT sum(reserved_ms) FROM plan_execution_attempt WHERE plan_id=?",
              Integer.class,
              id));
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void oldRewrittenExperienceLosesReusePermissionDuringUpgrade() throws Exception {
    String schema = "semantics_" + UUID.randomUUID().toString().replace("-", "");
    org.flywaydb.core.Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas(schema)
        .defaultSchema(schema)
        .target("29")
        .load()
        .migrate();
    var properties = new java.util.Properties();
    properties.setProperty("user", postgres.getUsername());
    properties.setProperty("password", postgres.getPassword());
    properties.setProperty("currentSchema", schema);
    try (var db = java.sql.DriverManager.getConnection(postgres.getJdbcUrl(), properties);
        var sql = db.createStatement()) {
      sql.execute(
          "INSERT INTO"
              + " procedural_memory(task_type,task_goal_summary,execution_path,step_count,success,owner_id,schema_version,path_hash,confirmed,reusable)"
              + " VALUES ('RESEARCH_PIPELINE','old"
              + " goal','{}'::jsonb,3,true,'owner',2,'old-hash',true,true)");
      org.flywaydb.core.Flyway.configure()
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas(schema)
          .defaultSchema(schema)
          .load()
          .migrate();
      try (var rows =
          sql.executeQuery(
              "SELECT confirmed,reusable,semantics_version,reuse_note FROM procedural_memory")) {
        assertTrue(rows.next());
        assertFalse(rows.getBoolean(1));
        assertFalse(rows.getBoolean(2));
        assertEquals(1, rows.getInt(3));
        assertTrue(rows.getString(4).contains("LEGACY_REWRITTEN"));
      }
    } finally {
      jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
    }
  }

  @Test
  void platformRedeliveryCreatesOneTaskAndPreservesGroupCoordinates() {
    var message =
        com.personaos.model.IncomingMessage.builder()
            .channel("TELEGRAM")
            .fromId("friend")
            .fromName("friend")
            .content("hello")
            .isGroup(true)
            .groupId("group-7")
            .externalEventId(UUID.randomUUID().toString())
            .build();
    String first = queue.submitInbound(message, false),
        second = queue.submitInbound(message, false);
    assertEquals(first, second);
    assertTrue(snapshots.load(first).getPayload().contains("group-7"));
    message.setExternalEventId(UUID.randomUUID().toString());
    assertNotEquals(first, queue.submitInbound(message, false));
  }

  @Test
  void cursorPaginationUsesStableServerOrderingAndRealTaskMetadata() {
    adminProperties.setToken("database-test-admin");
    task(TaskTypes.SOCIAL_REPLY);
    task(TaskTypes.SOCIAL_REPLY);
    task(TaskTypes.SOCIAL_REPLY);
    var page = taskPages.page("database-test-admin", null, null, TaskTypes.SOCIAL_REPLY, null, 2);
    assertNotNull(page.get("nextCursor"));
    var next =
        taskPages.page(
            "database-test-admin",
            String.valueOf(page.get("nextCursor")),
            null,
            TaskTypes.SOCIAL_REPLY,
            null,
            2);
    @SuppressWarnings("unchecked")
    var firstRows = (List<Map<String, Object>>) page.get("items");
    @SuppressWarnings("unchecked")
    var nextRows = (List<Map<String, Object>>) next.get("items");
    assertEquals("WECHAT", firstRows.get(0).get("channel"));
    assertEquals("social", firstRows.get(0).get("agentName"));
    assertTrue(
        nextRows.stream()
            .noneMatch(
                n -> firstRows.stream().anyMatch(f -> f.get("taskId").equals(n.get("taskId")))));
  }

  @Test
  void legacyDraftUpgradeRetainsAuditAndNeverReplaysNotifications() throws Exception {
    String schema = "upgrade_" + UUID.randomUUID().toString().replace("-", "");
    var flyway =
        org.flywaydb.core.Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .schemas(schema)
            .defaultSchema(schema)
            .target("22")
            .load();
    flyway.migrate();
    var properties = new java.util.Properties();
    properties.setProperty("user", postgres.getUsername());
    properties.setProperty("password", postgres.getPassword());
    properties.setProperty("currentSchema", schema);
    try (var connection = java.sql.DriverManager.getConnection(postgres.getJdbcUrl(), properties);
        var statement = connection.createStatement()) {
      statement.execute(
          "INSERT INTO"
              + " draft_message(draft_id,task_id,channel,to_id,draft_content,status,created_at,expires_at)"
              + " VALUES"
              + " ('old-a','old-task','WECHAT','friend','first','PENDING',now(),now()+interval '1"
              + " hour'),('old-b','old-task','WECHAT','friend','duplicate','PENDING',now()+interval"
              + " '1 second',now()+interval '1 hour')");
      org.flywaydb.core.Flyway.configure()
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas(schema)
          .defaultSchema(schema)
          .load()
          .migrate();
      try (var rows =
          statement.executeQuery(
              "SELECT status,operation_key FROM draft_message WHERE draft_id='old-b'")) {
        assertTrue(rows.next());
        assertEquals("LEGACY_REVIEW", rows.getString(1));
        assertNull(rows.getString(2));
      }
      try (var rows =
          statement.executeQuery(
              "SELECT (SELECT count(*) FROM business_upgrade_audit),(SELECT count(*) FROM"
                  + " draft_notification)")) {
        assertTrue(rows.next());
        assertEquals(2, rows.getInt(1));
        assertEquals(0, rows.getInt(2));
      }
    } finally {
      jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
    }
  }

  private ContentPiece piece() {
    return ContentPiece.builder()
        .topic("test")
        .script("script")
        .route("test")
        .status("SCRIPT_READY")
        .createdAt(LocalDateTime.now())
        .updatedAt(LocalDateTime.now())
        .build();
  }
}
