package com.personaos.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 运行时恢复的 PostgreSQL 集成测试。
 *
 * <p>普通单元测试只能验证 Mapper 调用是否发生，不能证明数据库行级锁、Flyway 迁移、 JSONB TypeHandler 和真实 SQL 条件是否一起工作。本测试使用
 * Testcontainers 启动临时 PostgreSQL，覆盖长任务断点续跑最关键的三条契约：
 *
 * <ol>
 *   <li>READY 任务并发领取时只能有一个 worker 成功。
 *   <li>RUNNING 任务租约过期后会被回收成 READY，等待重新调度。
 *   <li>业务断点写入 PostgreSQL 后，新的 Store 实例仍能读回恢复信息。
 * </ol>
 *
 * <p>如果本机没有 Docker，{@code disabledWithoutDocker = true} 会自动跳过该测试； 这不会影响日常单元测试，但有 Docker
 * 时可以真实验证断点续跑链路。
 */
@org.springframework.test.annotation.DirtiesContext(
    classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    properties = {
      "spring.task.scheduling.enabled=false",
      "personaos.runtime.worker.enabled=false",
      "personaos.runtime.dispatcher.enabled=false",
      "personaos.mcp.enabled=false",
      "personaos.rag.enabled=false"
    })
class RuntimeRecoveryPostgresIntegrationTest {

  /**
   * 临时 PostgreSQL 容器。使用 PostgreSQL 16 是为了贴近本项目 pgvector/RAG 预期部署版本； 该测试本身不需要 pgvector 扩展，只验证运行时核心表。
   */
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:16-alpine")
          .withDatabaseName("personaos_recovery_test")
          .withUsername("personaos")
          .withPassword("personaos");

  @Autowired private TaskSnapshotStore snapshotStore;

  @Autowired private TaskStateMapper taskStateMapper;

  @Autowired private TaskCheckpointMapper checkpointMapper;

  @Autowired private TaskCheckpointStore checkpointStore;

  @Autowired private com.personaos.approval.mapper.DraftMessageMapper draftMapper;

  @Autowired private com.personaos.mcp.PendingToolCallMapper pendingMapper;

  @Autowired private com.personaos.mcp.ToolApprovalStore approvalStore;

  @Autowired private com.personaos.dream.DreamInsightMapper dreamMapper;
  @Autowired private com.personaos.dream.DreamActionStore dreamStore;
  @Autowired private com.personaos.dream.DreamInsightService dreamService;
  @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
  @Autowired private javax.sql.DataSource dataSource;

  @Autowired private TaskSubmissionStore submissionStore;

  /** Concurrent identical HTTP retries create one READY task and preserve its original ID. */
  @Test
  void taskSubmissionKeyIsAtomicAndScoped() throws Exception {
    String key = UUID.randomUUID().toString();
    var executor = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      var first =
          executor.submit(
              () -> {
                await(start);
                return submissionStore.accept(submission("{}"), "console:execution", key);
              });
      var second =
          executor.submit(
              () -> {
                await(start);
                return submissionStore.accept(submission("{}"), "console:execution", key);
              });
      start.countDown();
      var a = first.get(10, TimeUnit.SECONDS);
      var b = second.get(10, TimeUnit.SECONDS);
      assertEquals(a.taskId(), b.taskId());
      assertTrue(a.created() != b.created());
      assertEquals(TaskStatus.READY, snapshotStore.load(a.taskId()).getStatus());
      assertEquals(
          a.taskId(), submissionStore.accept(submission("{}"), "console:execution", key).taskId());
      org.junit.jupiter.api.Assertions.assertThrows(
          TaskSubmissionException.class,
          () ->
              submissionStore.accept(submission("{\"different\":true}"), "console:execution", key));
      assertTrue(submissionStore.accept(submission("{}"), "console:research", key).created());
      assertEquals(
          2,
          jdbc.queryForObject(
              "SELECT count(*) FROM task_submission WHERE request_key=?", Integer.class, key));
    } finally {
      executor.shutdownNow();
    }
  }

  /** Failure after inserting the key rolls back the key, snapshot and audit together. */
  @Test
  void failedAcceptanceDoesNotLeaveAKeyOrPartialTask() {
    String key = UUID.randomUUID().toString();
    var state = submission("{}");
    state.setStatus(TaskStatus.READY); // Initial snapshots must start QUEUED.
    org.junit.jupiter.api.Assertions.assertThrows(
        RuntimeException.class, () -> submissionStore.accept(state, "console:execution", key));
    assertNull(snapshotStore.load(state.getTaskId()));
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT count(*) FROM task_submission WHERE request_key=?", Integer.class, key));
    assertTrue(submissionStore.accept(submission("{}"), "console:execution", key).created());
  }

  /** Even inside an outer transaction, the signal only follows durable acceptance. */
  @Test
  void redisFailureAndOuterRollbackLeaveAClaimableAcceptedTask() {
    var redis =
        org.mockito.Mockito.mock(org.springframework.data.redis.core.StringRedisTemplate.class);
    org.mockito.Mockito.when(redis.opsForList())
        .thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("offline"));
    var queue = new TaskQueue(redis, submissionStore);
    String taskId =
        transactions.execute(
            status -> {
              String accepted =
                  queue.submitSystemTask(
                      "TEST", "{}", 3, "test:outer", UUID.randomUUID().toString());
              // Read through a separate connection while the surrounding transaction is still open.
              assertEquals(
                  "READY",
                  jdbc.queryForObject(
                      "SELECT status FROM task_snapshot WHERE task_id=?", String.class, accepted));
              status.setRollbackOnly();
              return accepted;
            });
    assertEquals(TaskStatus.READY, snapshotStore.load(taskId).getStatus());
    assertTrue(snapshotStore.tryClaim(taskId, "recovery-test", Duration.ofMinutes(1)).isPresent());
  }

  private TaskState submission(String payload) {
    return TaskState.builder()
        .taskId(UUID.randomUUID().toString())
        .taskType("TEST")
        .payload(payload)
        .priority(3)
        .retryCount(0)
        .status(TaskStatus.QUEUED)
        .currentStep(TaskStep.QUEUED)
        .build();
  }

  /** 同时批准只生成一个候选，相反审核不能覆盖；新实例可读回持久结果。 */
  @Test
  void dreamConcurrentApprovalsAreIdempotentAndPersistActionResults() throws Exception {
    var insight = newDream();
    var executor = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      var first =
          executor.submit(
              () -> {
                await(start);
                return dreamService.approve(insight.getId());
              });
      var second =
          executor.submit(
              () -> {
                await(start);
                return dreamService.approve(insight.getId());
              });
      start.countDown();
      first.get(10, TimeUnit.SECONDS);
      second.get(10, TimeUnit.SECONDS);
      var saved = dreamStore.get(insight.getId());
      assertEquals("SUCCEEDED", saved.getActionStatus());
      assertNotNull(saved.getActionRuleId());
      assertEquals(
          saved.getActionRuleId(),
          dreamService.approve(insight.getId()).actionResult().hypothesisRuleId());
      assertEquals(
          1,
          jdbc.queryForObject(
              "SELECT count(*) FROM hypothesis_rule WHERE condition_key = ?",
              Integer.class,
              "dream|TASK_FAILURE_PATTERN|" + insight.getId()));
      org.junit.jupiter.api.Assertions.assertThrows(
          com.personaos.dream.DreamReviewConflictException.class,
          () -> dreamService.reject(insight.getId()));
      assertEquals("APPROVED", dreamStore.get(insight.getId()).getReviewStatus());
    } finally {
      executor.shutdownNow();
    }
  }

  /** 候选和完成结果同事务回滚；过期尝试被重新领取后，旧 token 不能完成。 */
  @Test
  void dreamCandidateRollbackAndExpiredAttemptAreRecoverable() {
    var insight = newDream();
    dreamStore.review(insight.getId(), com.personaos.dream.DreamReviewStatus.APPROVED);
    var attempt = dreamStore.claim(insight.getId());
    transactions.executeWithoutResult(
        status -> {
          assertTrue(dreamStore.executeCandidate(attempt));
          status.setRollbackOnly();
        });
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT count(*) FROM hypothesis_rule WHERE condition_key = ?",
            Integer.class,
            "dream|TASK_FAILURE_PATTERN|" + insight.getId()));
    assertEquals("RUNNING", dreamStore.get(insight.getId()).getActionStatus());
    jdbc.update(
        "UPDATE dream_insight SET action_deadline = ? WHERE id = ?",
        LocalDateTime.now().minusMinutes(1),
        insight.getId());
    var recovered = dreamStore.claim(insight.getId());
    assertNotNull(recovered);
    org.junit.jupiter.api.Assertions.assertNotEquals(
        attempt.getActionToken(), recovered.getActionToken());
    org.junit.jupiter.api.Assertions.assertFalse(
        dreamStore.complete(
            attempt,
            new com.personaos.dream.DreamActionExecutor.ActionResult(
                "AUTO_EXECUTED", "old", 1, null)));
    assertTrue(dreamStore.executeCandidate(recovered));
  }

  /** 待审唯一键只去重当前提醒；审核后的同摘要新提醒仍可以保存。 */
  @Test
  void dreamPendingDeduplicationPreservesReviewedHistory() {
    var insight = newDream();
    var duplicate =
        com.personaos.dream.DreamInsight.builder()
            .insightType(insight.getInsightType())
            .summary(insight.getSummary())
            .sourceRefs(Map.of())
            .proposedAction(Map.of())
            .createdAt(LocalDateTime.now())
            .build();
    assertEquals(0, dreamMapper.insertPending(duplicate));
    dreamStore.review(insight.getId(), com.personaos.dream.DreamReviewStatus.REJECTED);
    assertEquals(1, dreamMapper.insertPending(duplicate));
  }

  /** V19 存量升级：保留重复正文，不重放历史已批准动作，关联已存在候选。 */
  @Test
  void dreamMigrationPreservesLegacyDecisionsAndDuplicates() {
    String schema = "upgrade_" + UUID.randomUUID().toString().replace("-", "");
    org.flywaydb.core.Flyway.configure()
        .dataSource(dataSource)
        .schemas(schema)
        .defaultSchema(schema)
        .target("19")
        .load()
        .migrate();
    jdbc.update(
        "INSERT INTO "
            + schema
            + ".dream_insight(insight_type, summary) VALUES ('X', 'duplicate'), ('X',"
            + " 'duplicate')");
    Long legacy =
        jdbc.queryForObject(
            "INSERT INTO "
                + schema
                + ".dream_insight(insight_type, summary, review_status) VALUES ('X', 'old',"
                + " 'APPROVED') RETURNING id",
            Long.class);
    Long known =
        jdbc.queryForObject(
            "INSERT INTO "
                + schema
                + ".dream_insight(insight_type, summary, review_status) VALUES ('X', 'known',"
                + " 'APPROVED') RETURNING id",
            Long.class);
    jdbc.update(
        "INSERT INTO "
            + schema
            + ".hypothesis_rule(owner_id, rule_type, condition_key) VALUES ('__SYSTEM__',"
            + " 'DREAM_INSIGHT', ?)",
        "dream|X|" + known);
    org.flywaydb.core.Flyway.configure()
        .dataSource(dataSource)
        .schemas(schema)
        .defaultSchema(schema)
        .load()
        .migrate();
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT count(*) FROM " + schema + ".dream_insight WHERE review_status='SUPERSEDED'",
            Integer.class));
    assertEquals(
        "LEGACY_REVIEW",
        jdbc.queryForObject(
            "SELECT action_status FROM " + schema + ".dream_insight WHERE id=?",
            String.class,
            legacy));
    assertEquals(
        "SUCCEEDED",
        jdbc.queryForObject(
            "SELECT action_status FROM " + schema + ".dream_insight WHERE id=?",
            String.class,
            known));
    assertEquals(
        4, jdbc.queryForObject("SELECT count(*) FROM " + schema + ".dream_insight", Integer.class));
  }

  private com.personaos.dream.DreamInsight newDream() {
    var insight =
        com.personaos.dream.DreamInsight.builder()
            .insightType("TASK_FAILURE_PATTERN")
            .summary("test-" + UUID.randomUUID())
            .sourceRefs(Map.of())
            .proposedAction(Map.of("action", "review"))
            .confidence(0.7)
            .reviewStatus("PENDING_REVIEW")
            .createdAt(LocalDateTime.now())
            .build();
    assertEquals(1, dreamMapper.insertPending(insight));
    return insight;
  }

  /** Real SQL contract: deduplication, dispatch fencing, expiry and owner reconciliation. */
  @Test
  void mcpAttemptRecoveryFencesStaleCompletions() {
    var pending =
        com.personaos.mcp.PendingToolCall.builder()
            .toolName("write")
            .argumentsJson("{}")
            .requestKey(UUID.randomUUID().toString())
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();
    var created = approvalStore.request(pending);
    assertTrue(created.created());
    var reused = approvalStore.request(pending);
    org.junit.jupiter.api.Assertions.assertFalse(reused.created());
    assertEquals("{}", reused.pending().getArgumentsJson());
    Long id = created.pending().getId();
    assertTrue(approvalStore.reserve(id, "old-attempt", LocalDateTime.now().plusMinutes(2)));
    org.junit.jupiter.api.Assertions.assertFalse(
        approvalStore.reserve(id, "racing-attempt", LocalDateTime.now().plusMinutes(2)));
    assertTrue(approvalStore.begin(id, "old-attempt", LocalDateTime.now().plusMinutes(2)));
    var executing = pendingMapper.selectById(id);
    executing.setExecutionDeadline(LocalDateTime.now().minusMinutes(1));
    pendingMapper.updateById(executing);
    assertTrue(approvalStore.expire(executing));
    assertEquals("UNCERTAIN", pendingMapper.selectById(id).getStatus());
    org.junit.jupiter.api.Assertions.assertFalse(
        approvalStore.settle(id, "old-attempt", "EXECUTING", "EXECUTED", "late", "late worker"));
    assertTrue(
        approvalStore.settle(
            id, "old-attempt", "UNCERTAIN", "PENDING", null, "owner verified no dispatch"));
    assertTrue(approvalStore.reserve(id, "new-attempt", LocalDateTime.now().plusMinutes(2)));
    org.junit.jupiter.api.Assertions.assertFalse(
        approvalStore.settle(id, "old-attempt", "UNCERTAIN", "EXECUTED", "stale", "stale page"));
    assertTrue(approvalStore.begin(id, "new-attempt", LocalDateTime.now().plusMinutes(2)));
    assertTrue(approvalStore.settle(id, "new-attempt", "EXECUTING", "EXECUTED", "done", "success"));
    assertTrue(pendingMapper.selectById(id).isEventPending());
    assertEquals(1, pendingMapper.markDelivered(id, "EXECUTED", "new-attempt"));
    org.junit.jupiter.api.Assertions.assertFalse(pendingMapper.selectById(id).isEventPending());
  }

  @Autowired private com.personaos.orchestration.PlanStore planStore;

  @Autowired private com.personaos.memory.ProceduralMemoryMapper proceduralMapper;

  @Autowired private com.personaos.memory.longterm.service.RuleActivationService ruleActivation;

  @Autowired private org.springframework.transaction.support.TransactionTemplate transactions;

  /** JSON 数组/历史描述均可往返；统计别名和 BOOLEAN 聚合必须由真实 PostgreSQL 验证。 */
  @Test
  void proceduralJsonbAndApprovedSourceRoundTrip() {
    String type = "PATH_" + UUID.randomUUID();
    var approved =
        com.personaos.memory.ProceduralMemory.builder()
            .taskType(type)
            .taskGoalSummary("approved source")
            .executionPath("[\"collect\",\"review\",\"report\"]")
            .stepCount(3)
            .success(true)
            .confidenceScore(0.6)
            .build();
    var other =
        com.personaos.memory.ProceduralMemory.builder()
            .taskType(type)
            .taskGoalSummary("other source")
            .executionPath("historical plain description")
            .stepCount(3)
            .success(true)
            .confidenceScore(0.9)
            .build();
    proceduralMapper.insert(approved);
    proceduralMapper.insert(other);
    proceduralMapper.insert(
        com.personaos.memory.ProceduralMemory.builder()
            .taskType(type)
            .executionPath("[\"failed\"]")
            .stepCount(3)
            .success(false)
            .build());
    assertEquals(
        "historical plain description",
        proceduralMapper.selectById(other.getId()).getExecutionPath());
    assertEquals(
        approved.getId(),
        proceduralMapper
            .findByTaskTypeAndExecutionPath(type, "[ \"collect\", \"review\", \"report\" ]")
            .getId());
    assertEquals(
        other.getId(),
        proceduralMapper
            .findByTaskTypeAndExecutionPath(type, "historical plain description")
            .getId());
    var stats =
        proceduralMapper.getSuccessStatsByTaskType().stream()
            .filter(row -> type.equals(row.get("taskType")))
            .findFirst()
            .orElseThrow();
    assertEquals(3L, ((Number) stats.get("total")).longValue());
    assertEquals(2L, ((Number) stats.get("successCount")).longValue());

    var candidate =
        com.personaos.memory.longterm.model.HypothesisRule.builder()
            .id(1L)
            .ruleType("PROCEDURAL_PATH")
            .status("APPROVED")
            .conditionJson(Map.of("taskType", type))
            .actionJson(
                Map.of(
                    "kind",
                    "REUSE_PATH",
                    "executionPath",
                    approved.getExecutionPath(),
                    "proceduralMemoryId",
                    approved.getId()))
            .build();
    // 生效与审核共用事务；锁定的必须是已批准的来源，不能改选更高分路径。
    boolean activated =
        Boolean.TRUE.equals(
            transactions.execute(status -> ruleActivation.activate(candidate).success()));
    assertTrue(activated);
    assertEquals(0.99, proceduralMapper.selectById(approved.getId()).getConfidenceScore());
    assertEquals(0.9, proceduralMapper.selectById(other.getId()).getConfidenceScore());
    approved.setExecutionPath("[\"changed\",\"review\",\"report\"]");
    approved.setConfidenceScore(0.5);
    proceduralMapper.updateById(approved);
    boolean changedSourceActivated =
        Boolean.TRUE.equals(
            transactions.execute(status -> ruleActivation.activate(candidate).success()));
    org.junit.jupiter.api.Assertions.assertFalse(changedSourceActivated);
    assertEquals(0.5, proceduralMapper.selectById(approved.getId()).getConfidenceScore());
  }

  /** 旧租约不能修改步骤输出/错误/聚合状态；新持有者可恢复 RUNNING 步骤。 */
  @Test
  void planStepWritesAreFencedAfterTaskReclaim() {
    String taskId = "plan-fence-" + UUID.randomUUID();
    createReadyTask(taskId);
    var definition =
        new com.personaos.orchestration.PlanDefinition(
            "RESEARCH_PIPELINE",
            java.util.List.of(
                com.personaos.orchestration.PlanDefinition.StepTemplate.of(
                    "one", "INTERNAL", Map.of())));
    var plan = planStore.findOrCreate(taskId, definition).orElseThrow();
    var step = planStore.listSteps(plan.getId()).get(0);
    var oldContext =
        new com.personaos.agent.TaskRunContext(taskId, "RESEARCH_PIPELINE", "{}", 0, "old-owner");
    var newContext =
        new com.personaos.agent.TaskRunContext(taskId, "RESEARCH_PIPELINE", "{}", 0, "new-owner");
    TaskState old =
        snapshotStore.tryClaim(taskId, "old-owner", Duration.ofMinutes(2)).orElseThrow();
    assertTrue(planStore.claimStep(oldContext, step.getId()));
    old.setLeaseExpiresAt(LocalDateTime.now().minusSeconds(5));
    taskStateMapper.updateById(old);
    snapshotStore.reclaimExpiredLeases(200);
    snapshotStore.tryClaim(taskId, "new-owner", Duration.ofMinutes(2)).orElseThrow();
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalStateException.class,
        () -> planStore.completeStep(oldContext, step, Map.of("result", "late")));
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalStateException.class, () -> planStore.failStep(oldContext, step, "late failure"));
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalStateException.class,
        () -> planStore.markPlanStatus(oldContext, plan.getId(), "DONE"));
    assertTrue(planStore.claimStep(newContext, step.getId()));
    planStore.completeStep(newContext, step, Map.of("result", "current"));
    planStore.markPlanStatus(newContext, plan.getId(), "DONE");
    assertEquals("current", planStore.listSteps(plan.getId()).get(0).getOutputJson().get("result"));
    assertEquals("DONE", planStore.findOrCreate(taskId, definition).orElseThrow().getStatus());
  }

  /** Both concurrent transactions must finish normally and observe the same complete plan. */
  @Test
  void concurrentPlanCreationDoesNotAbortLosingTransaction() throws Exception {
    String taskId = "plan-race-" + UUID.randomUUID();
    createReadyTask(taskId);
    var definition =
        new com.personaos.orchestration.PlanDefinition(
            "RESEARCH_PIPELINE",
            java.util.List.of(
                com.personaos.orchestration.PlanDefinition.StepTemplate.of(
                    "one", "INTERNAL", Map.of("action", "daily_review"))));
    var pool = Executors.newFixedThreadPool(2);
    var start = new CountDownLatch(1);
    try {
      java.util.concurrent.Callable<Long> create =
          () -> {
            start.await();
            return planStore.findOrCreate(taskId, definition).orElseThrow().getId();
          };
      var first = pool.submit(create);
      var second = pool.submit(create);
      start.countDown();
      Long id = first.get(10, TimeUnit.SECONDS);
      assertEquals(id, second.get(10, TimeUnit.SECONDS));
      assertEquals(1, planStore.listSteps(id).size());
    } finally {
      pool.shutdownNow();
    }
  }

  @DynamicPropertySource
  static void datasourceProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Test
  void claimReclaimAndCheckpointSurvivePostgresRoundTrip() throws Exception {
    String taskId = "recovery-" + UUID.randomUUID();
    createReadyTask(taskId);

    // 并发领取验证的是数据库 UPDATE ... WHERE status='READY' 的原子性。
    AtomicInteger successfulClaims = claimConcurrently(taskId);
    assertEquals(1, successfulClaims.get(), "同一个 READY 任务只能被一个 worker 领取");

    TaskState running = snapshotStore.load(taskId);
    assertEquals(TaskStatus.RUNNING, running.getStatus());
    assertNotNull(running.getClaimedBy());

    // 模拟 worker 进程崩溃：没有心跳续租，lease_expires_at 已经过期。
    running.setLeaseExpiresAt(LocalDateTime.now().minusSeconds(5));
    taskStateMapper.updateById(running);

    int reclaimed = snapshotStore.reclaimExpiredLeases(10);
    assertEquals(1, reclaimed, "租约过期的 RUNNING 任务应被回收到 READY");

    TaskState readyAgain = snapshotStore.load(taskId);
    assertEquals(TaskStatus.READY, readyAgain.getStatus());
    assertNull(readyAgain.getClaimedBy());
    assertNull(readyAgain.getLeaseExpiresAt());

    checkpointStore.save(
        taskId,
        "ContentAgent",
        "SCRIPT_GENERATED",
        TaskCheckpointStore.STATUS_DONE,
        Map.of("contentPieceId", 123L, "summary", "脚本已生成"),
        "VIDEO_APPROVAL_REQUESTED");

    // 用新的 Store 实例读取同一个 Mapper，模拟应用重启后从 PostgreSQL 恢复业务断点。
    TaskCheckpointStore restartedStore = new TaskCheckpointStore(checkpointMapper);
    TaskCheckpoint checkpoint = restartedStore.find(taskId, "SCRIPT_GENERATED");

    assertNotNull(checkpoint);
    assertEquals(TaskCheckpointStore.STATUS_DONE, checkpoint.getStatus());
    assertEquals("VIDEO_APPROVAL_REQUESTED", checkpoint.getNextStepKey());
    assertEquals("脚本已生成", checkpoint.getPayload().get("summary"));
  }

  @Test
  void oldClaimCannotCompleteOrRetryNewClaim() {
    String taskId = "fence-" + UUID.randomUUID();
    createReadyTask(taskId);
    TaskState old =
        snapshotStore.tryClaim(taskId, "worker:old", Duration.ofSeconds(30)).orElseThrow();
    old.setLeaseExpiresAt(LocalDateTime.now().minusSeconds(5));
    taskStateMapper.updateById(old);
    snapshotStore.reclaimExpiredLeases(200);
    snapshotStore.tryClaim(taskId, "worker:new", Duration.ofSeconds(30)).orElseThrow();
    org.junit.jupiter.api.Assertions.assertFalse(
        snapshotStore.finishClaim(
            taskId, "worker:old", TaskStatus.DONE, TaskStep.COMPLETED, null, null, null));
    org.junit.jupiter.api.Assertions.assertFalse(
        snapshotStore.finishClaim(
            taskId,
            "worker:old",
            TaskStatus.READY,
            TaskStep.RETRY_QUEUED,
            "late failure",
            null,
            3));
    assertEquals("worker:new", snapshotStore.load(taskId).getClaimedBy());
    assertTrue(
        snapshotStore.finishClaim(
            taskId,
            "worker:new",
            TaskStatus.SUSPENDED,
            TaskStep.AWAITING_APPROVAL,
            null,
            "draft",
            null));
    assertTrue(snapshotStore.resumeForDispatch(taskId));
    assertEquals(TaskStatus.READY, snapshotStore.load(taskId).getStatus());
    assertNull(snapshotStore.load(taskId).getLeaseExpiresAt());
  }

  @Test
  void concurrentDraftDecisionsHaveOnlyOneWinner() throws Exception {
    String id = UUID.randomUUID().toString();
    draftMapper.insert(
        com.personaos.approval.model.DraftMessage.builder()
            .draftId(id)
            .channel("WECHAT")
            .toId("friend")
            .draftContent("reply")
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .expiresAt(LocalDateTime.now().plusMinutes(30))
            .build());
    var executor = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      var first =
          executor.submit(
              () -> {
                await(start);
                return draftMapper.claimPending(
                    id, "SENDING", "approved content", LocalDateTime.now());
              });
      var second =
          executor.submit(
              () -> {
                await(start);
                return draftMapper.claimPending(id, "REJECTED", null, LocalDateTime.now());
              });
      start.countDown();
      assertEquals(1, first.get() + second.get());
      assertEquals(0, draftMapper.transition(id, "PENDING", "EXPIRED", LocalDateTime.now()));
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void reconciliationQueryFindsUnconsumedTerminalApproval() {
    String taskId = "decision-" + UUID.randomUUID();
    createReadyTask(taskId);
    var pending =
        com.personaos.mcp.PendingToolCall.builder()
            .taskId(taskId)
            .agentName("content")
            .toolName("content_generate_video")
            .argumentsJson("{}")
            .risk("L3_EXTERNAL_WRITE")
            .status("EXECUTED")
            .createdAt(LocalDateTime.now())
            .resultContent("video")
            .build();
    pendingMapper.insert(pending);
    checkpointStore.save(
        taskId,
        "content",
        "VIDEO_APPROVAL_REQUESTED",
        TaskCheckpointStore.STATUS_SUSPENDED,
        Map.of("pendingToolCallId", pending.getId()),
        null);
    assertTrue(
        pendingMapper.findContentDecisionsToReconcile().stream()
            .anyMatch(item -> item.getId().equals(pending.getId())));
  }

  private void createReadyTask(String taskId) {
    snapshotStore.save(
        TaskState.builder()
            .taskId(taskId)
            .taskType("CONTENT_PRODUCTION")
            .status(TaskStatus.QUEUED)
            .currentStep(TaskStep.QUEUED)
            .fromId("owner")
            .fromName("主人")
            .content("生成内容任务")
            .payload("{\"topic\":\"runtime recovery\"}")
            .priority(1)
            .retryCount(0)
            .scheduledAt(LocalDateTime.now().minusSeconds(1))
            .build());
    snapshotStore.markReady(taskId, "integration test ready");
  }

  private AtomicInteger claimConcurrently(String taskId) throws InterruptedException {
    AtomicInteger successfulClaims = new AtomicInteger();
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);

    for (int i = 0; i < 2; i++) {
      String worker = "worker-" + i;
      executor.submit(
          () -> {
            await(start);
            snapshotStore
                .tryClaim(taskId, worker, Duration.ofSeconds(30))
                .ifPresent(ignored -> successfulClaims.incrementAndGet());
          });
    }

    start.countDown();
    executor.shutdown();
    assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS), "并发 claim 测试线程应在 10 秒内结束");
    return successfulClaims;
  }

  private void await(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("等待并发 claim 启动信号时被中断", e);
    }
  }
}
