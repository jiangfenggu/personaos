package com.personaos.orchestration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.agent.TaskRunContext;
import com.personaos.infra.ApiProblemException;
import com.personaos.runtime.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 同一 task_plan 状态源的 v2 写入口：任务行→计划行→步骤行，所有事务保持相同锁顺序。 网络在 Engine/Runner 中执行，本类只提交数据库状态。每次步骤尝试另有
 * token，阻止超时调用迟到回写。 v1 记录仍由原 PlanStore 执行，升级不改变历史计划结构。
 */
@Service
@RequiredArgsConstructor
public class PlanV2Store {
  private final JdbcTemplate jdbc;
  private final TaskSnapshotStore snapshots;
  private final TaskPlanStepMapper steps;
  private final ObjectMapper json;
  private final PlanBudgetStore budgets;

  public Map<String, Object> find(String taskId) {
    var rows = jdbc.queryForList("SELECT * FROM task_plan WHERE task_id=?", taskId);
    return rows.isEmpty() ? null : rows.get(0);
  }

  public List<TaskPlanStep> steps(long planId) {
    return steps.selectList(
        new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<TaskPlanStep>()
            .eq(TaskPlanStep::getPlanId, planId)
            .orderByAsc(TaskPlanStep::getStepOrder));
  }

  public DagDefinition definition(Map<String, Object> plan) {
    try {
      return json.readValue(String.valueOf(plan.get("definition")), DagDefinition.class);
    } catch (Exception e) {
      throw new IllegalStateException("persisted plan definition is invalid", e);
    }
  }

  public String encode(Object object) {
    try {
      return json.writeValueAsString(object);
    } catch (Exception e) {
      throw new IllegalArgumentException("cannot encode plan data", e);
    }
  }

  /** 在任何模型规划之前保存预算和计划身份；崩溃后的新 Worker 不能重新获得完整预算。 */
  @Transactional
  public Map<String, Object> prepare(TaskRunContext context, String owner, String goal) {
    snapshots.requireActiveClaim(context.taskId(), context.leaseOwner());
    var existing = find(context.taskId());
    if (existing != null) return existing;
    jdbc.update(
        "INSERT INTO"
            + " task_plan(task_id,plan_source,schema_version,accounting_version,owner_id,goal,approval_status)"
            + " VALUES (?,'AI',2,2,?,?,'PLANNING')",
        context.taskId(),
        owner,
        goal);
    return find(context.taskId());
  }

  /** 规划尝试包含第一次生成和最多一次修正；次数也持久化，重启不重新计算。 */
  @Transactional
  public Attempt beginPlanning(TaskRunContext context, long planId) {
    lock(context, planId);
    budgets.recover(planId, "PLANNING", "definition");
    int count =
        jdbc.queryForObject(
            "SELECT count(*) FROM plan_execution_attempt WHERE plan_id=? AND phase='PLANNING'",
            Integer.class,
            planId);
    if (count >= 2) return null;
    String token = UUID.randomUUID().toString();
    var reserved = budgets.reserve(planId, "PLANNING", "definition", token, 120000, true);
    return reserved == null ? null : new Attempt(token, reserved.remainingMs());
  }

  @Transactional
  public void finishPlanning(
      TaskRunContext context, long planId, String token, com.personaos.ai.AiChatResult result) {
    lock(context, planId);
    boolean onTime = budgets.timeout(token) > 0;
    if (!budgets.close(
        planId,
        token,
        result.inputTokens(),
        result.outputTokens(),
        result.success() ? "RETURNED" : "FAILED")) throw ApiProblemException.conflict("规划尝试已结束");
    jdbc.update(
        "UPDATE task_plan SET planning_response=?,planning_error=? WHERE id=?",
        result.success() && onTime ? result.reply() : null,
        result.success() && onTime ? null : "规划调用失败或超过期限",
        planId);
  }

  public Map<String, Object> budget(long planId) {
    return budgets.summary(planId);
  }

  /**
   * 冻结首次执行计划。任务行锁把同一任务的并发创建串行化，所有节点和依赖与计划一起提交。
   *
   * @param context 当前 Worker 注入的可信租约
   * @param owner 服务端解析的数据所有者
   * @param goal 本次目标，只作为数据，不授予工具权限
   * @param definition 已通过 DagValidator 的版本化结构
   * @param source STATIC、AI 或 PROCEDURAL_MEMORY
   * @param pathId 采用经验时的来源 ID，否则为空
   * @param reason 面向排障的选择或回退原因
   * @param needsReview 是否在执行第一步之前等待计划审核
   * @return 已创建或先前存在的计划；重跑不能替换已有结构
   */
  @Transactional
  public Map<String, Object> create(
      TaskRunContext context,
      String owner,
      String goal,
      DagDefinition definition,
      String source,
      Long pathId,
      String reason,
      boolean needsReview) {
    snapshots.requireActiveClaim(context.taskId(), context.leaseOwner());
    var existing = find(context.taskId());
    if (existing != null && existing.get("definition") != null) return existing;
    if (existing == null) existing = prepare(context, owner, goal);
    Long id = ((Number) existing.get("id")).longValue();
    if (budgets.remaining(id) <= 0) {
      terminalLocked(context, id, false, "execution budget exhausted during planning");
      return find(context.taskId());
    }
    jdbc.update(
        "UPDATE task_plan SET"
            + " plan_source=?,definition=?::jsonb,approval_status=?,source_path_id=?,selection_reason=?,planning_error=NULL"
            + " WHERE id=?",
        source,
        encode(definition),
        needsReview ? "PENDING" : "APPROVED",
        pathId,
        reason,
        id);
    int order = 0;
    for (var n : definition.nodes()) {
      jdbc.update(
          "INSERT INTO task_plan_step(plan_id,step_order,step_key,step_type,input_json,max_retries)"
              + " VALUES (?,?,?,?,?::jsonb,2)",
          id,
          ++order,
          n.key(),
          n.type(),
          encode(n.input()));
    }
    for (var n : definition.nodes())
      for (String dependency : n.dependsOn())
        jdbc.update(
            "INSERT INTO task_plan_dependency(plan_id,step_key,depends_on) VALUES (?,?,?)",
            id,
            n.key(),
            dependency);
    if (needsReview)
      jdbc.update("INSERT INTO plan_approval(plan_id,step_key) VALUES (?,'__plan__')", id);
    return find(context.taskId());
  }

  /** 领取同时预留有界尝试时间。崩溃后的未知运行时间按预留上限保守计费，不能通过重启重置预算。 */
  @Transactional
  public Attempt begin(TaskRunContext context, long planId, long stepId) {
    var plan = lock(context, planId);
    var step =
        jdbc.queryForMap(
            "SELECT * FROM task_plan_step WHERE id=? AND plan_id=? FOR UPDATE", stepId, planId);
    if ("RUNNING".equals(step.get("status")))
      budgets.recover(planId, "STEP", String.valueOf(stepId));
    if (!Set.of("PENDING", "RUNNING").contains(String.valueOf(step.get("status"))))
      throw ApiProblemException.conflict("步骤不能领取");
    String token = UUID.randomUUID().toString();
    var reserved =
        budgets.reserve(
            planId,
            "STEP",
            String.valueOf(stepId),
            token,
            120000,
            "AI_CALL".equals(step.get("step_type")));
    if (reserved == null) {
      terminalLocked(context, planId, false, "execution budget exhausted");
      return null;
    }
    long timeout = reserved.remainingMs();
    jdbc.update(
        "UPDATE task_plan_step SET"
            + " status='RUNNING',attempt_token=?,attempt_started_at=?,attempt_deadline=?,updated_at=?"
            + " WHERE id=?",
        token,
        LocalDateTime.now(),
        Timestamp.from(reserved.deadline()).toLocalDateTime(),
        LocalDateTime.now(),
        stepId);
    return new Attempt(token, timeout);
  }

  /**
   * 核对租约与步骤尝试后提交输出、挂起或重试。用量和活动时间在同一事务累计。
   *
   * @param context 当前任务执行身份
   * @param planId 所属持久计划
   * @param stepId 被领取的节点
   * @param token begin 返回的本次尝试标识；不能使用重新查询的 token
   * @param result Runner 返回值，网络异常应明确转换为失败或未知结果等待
   * @return true 表示节点回到 PENDING，Engine 可以按剩余预算重试；false 需读取结果或计划终态
   * @throws ApiProblemException 任务、计划或步骤已不属于该执行者
   */
  @Transactional
  public boolean finish(
      TaskRunContext context,
      long planId,
      long stepId,
      String token,
      StepRunner.StepResult result) {
    lock(context, planId);
    var step =
        jdbc.queryForMap(
            "SELECT * FROM task_plan_step WHERE id=? AND plan_id=? FOR UPDATE", stepId, planId);
    if (!"RUNNING".equals(step.get("status")) || !token.equals(step.get("attempt_token")))
      throw ApiProblemException.conflict("步骤尝试已改变");
    if (((Timestamp) step.get("attempt_deadline")).before(Timestamp.from(Instant.now())))
      result = StepRunner.StepResult.failed("step attempt deadline exceeded");
    Long input =
        result.output() != null && result.output().get("inputTokens") instanceof Number n
            ? n.longValue()
            : null;
    Long output =
        result.output() != null && result.output().get("outputTokens") instanceof Number n
            ? n.longValue()
            : null;
    budgets.close(planId, token, input, output, result.outcome().name());
    if ("AI_CALL".equals(step.get("step_type"))) {
      Object measured = result.output() == null ? null : result.output().get("tokenUsed");
      jdbc.update(
          "UPDATE task_plan_step SET measured_tokens=measured_tokens+?,usage_unknown=usage_unknown"
              + " OR ? WHERE id=?",
          measured instanceof Number n ? n.longValue() : 0,
          !(measured instanceof Number),
          stepId);
    }
    var plan = find(context.taskId());
    if (((Number) plan.get("active_ms")).longValue()
        >= ((Number) plan.get("budget_ms")).longValue()) {
      terminalLocked(context, planId, false, "execution budget exhausted");
      return false;
    }
    if (result.outcome() == StepRunner.StepResult.Outcome.DONE) {
      jdbc.update(
          "UPDATE task_plan_step SET"
              + " status='DONE',output_json=?::jsonb,error_message=NULL,attempt_started_at=NULL,pending_ref=NULL"
              + " WHERE id=?",
          encode(result.output()),
          stepId);
    } else if (result.outcome() == StepRunner.StepResult.Outcome.SUSPEND) {
      if (result.pendingRef() == null)
        throw new IllegalStateException("suspension requires durable reference");
      jdbc.update(
          "UPDATE task_plan_step SET status='SUSPENDED',pending_ref=?,attempt_started_at=NULL WHERE"
              + " id=?",
          result.pendingRef(),
          stepId);
    } else {
      int retry = ((Number) step.get("retry_count")).intValue();
      if (retry < 2) {
        jdbc.update(
            "UPDATE task_plan_step SET"
                + " status='PENDING',retry_count=retry_count+1,error_message=?,attempt_started_at=NULL"
                + " WHERE id=?",
            result.message(),
            stepId);
        return true;
      }
      jdbc.update(
          "UPDATE task_plan_step SET status='FAILED',error_message=?,attempt_started_at=NULL WHERE"
              + " id=?",
          result.message(),
          stepId);
      terminalLocked(context, planId, false, result.message());
    }
    return false;
  }

  private Map<String, Object> lock(TaskRunContext context, long planId) {
    snapshots.requireActiveClaim(context.taskId(), context.leaseOwner());
    var plan =
        jdbc.queryForMap(
            "SELECT * FROM task_plan WHERE id=? AND task_id=? FOR UPDATE",
            planId,
            context.taskId());
    if (!"ACTIVE".equals(plan.get("status"))) throw ApiProblemException.conflict("计划已结束");
    return plan;
  }

  /** 计划终态和经验 outbox 原子提交；进程退出不会遗漏采集，失败计划的未执行节点标为 SKIPPED。 */
  @Transactional
  public void terminal(TaskRunContext context, long planId, boolean success, String reason) {
    var plan = lock(context, planId);
    boolean over =
        ((Number) plan.get("active_ms")).longValue()
            >= ((Number) plan.get("budget_ms")).longValue();
    terminalLocked(context, planId, success && !over, over ? "execution budget exhausted" : reason);
  }

  private void terminalLocked(TaskRunContext context, long planId, boolean success, String reason) {
    jdbc.update(
        "UPDATE task_plan SET status=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",
        success ? "DONE" : "FAILED",
        planId);
    if (!success)
      jdbc.update(
          "UPDATE task_plan_step SET status='SKIPPED',error_message=? WHERE plan_id=? AND status IN"
              + " ('PENDING','RUNNING','SUSPENDED')",
          reason,
          planId);
    jdbc.update(
        "INSERT INTO plan_experience_outbox(plan_id,task_type,success) VALUES (?,?,?) ON CONFLICT"
            + " DO NOTHING",
        planId,
        context.taskType(),
        success);
  }

  /** 审批门可以在任务写入 SUSPENDED 前被处理；恢复扫描负责补齐这个时间窗口。 */
  @Transactional
  public Map<String, Object> gate(TaskRunContext context, long planId, String stepKey) {
    lock(context, planId);
    jdbc.update(
        "INSERT INTO plan_approval(plan_id,step_key) VALUES (?,?) ON CONFLICT DO NOTHING",
        planId,
        stepKey);
    return jdbc.queryForMap(
        "SELECT * FROM plan_approval WHERE plan_id=? AND step_key=?", planId, stepKey);
  }

  @Transactional
  public Map<String, Object> decide(long id, long version, String decision, String note) {
    if (!Set.of("APPROVED", "REJECTED").contains(decision))
      throw ApiProblemException.invalid("计划审核结论无效");
    var found =
        jdbc.queryForList(
            "SELECT a.*,p.task_id FROM plan_approval a JOIN task_plan p ON p.id=a.plan_id WHERE"
                + " a.id=?",
            id);
    if (found.isEmpty()) throw ApiProblemException.missing("计划审批不存在");
    String taskId = (String) found.get(0).get("task_id");
    snapshots.lockForBusiness(taskId);
    var row = jdbc.queryForMap("SELECT * FROM plan_approval WHERE id=? FOR UPDATE", id);
    if (decision.equals(row.get("status"))) return row;
    if (!"PENDING".equals(row.get("status"))
        || ((Number) row.get("version")).longValue() != version)
      throw ApiProblemException.conflict("审批结论或版本已改变");
    var plan = find(taskId);
    if (!"ACTIVE".equals(plan.get("status"))) throw ApiProblemException.conflict("计划已结束");
    jdbc.update(
        "UPDATE plan_approval SET status=?,version=version+1,note=?,decided_at=CURRENT_TIMESTAMP"
            + " WHERE id=?",
        decision,
        note,
        id);
    if ("__plan__".equals(row.get("step_key")))
      jdbc.update(
          "UPDATE task_plan SET approval_status=?,version=version+1 WHERE id=?",
          decision,
          row.get("plan_id"));
    reconcile(taskId);
    return jdbc.queryForMap("SELECT * FROM plan_approval WHERE id=?", id);
  }

  /** 持久审批结果只改变步骤状态，不再次调用工具。 */
  @Transactional
  public void reconcile(String taskId) {
    var state = snapshots.lockForBusiness(taskId);
    if (state == null || state.getStatus() != TaskStatus.SUSPENDED) return;
    var plan = find(taskId);
    if (plan == null || ((Number) plan.get("schema_version")).intValue() != 2) return;
    long planId = ((Number) plan.get("id")).longValue();
    boolean wake =
        state.getCurrentStep() == TaskStep.PLAN_REVIEW
            && !"PENDING".equals(plan.get("approval_status"));
    for (var step : steps(planId)) {
      if (!"SUSPENDED".equals(step.getStatus()) || step.getPendingRef() == null) continue;
      String[] ref = step.getPendingRef().split(":", 2);
      if (ref.length != 2) continue;
      var rows =
          jdbc.queryForList(
              ref[0].equals("mcp")
                  ? "SELECT status,result_content FROM pending_tool_call WHERE id=? AND task_id=?"
                  : "SELECT status,note AS result_content FROM plan_approval WHERE id=? AND"
                      + " plan_id=(SELECT id FROM task_plan WHERE task_id=?)",
              Long.valueOf(ref[1]),
              taskId);
      if (rows.isEmpty()) continue;
      var result = rows.get(0);
      String status = String.valueOf(result.get("status"));
      if (!Set.of("EXECUTED", "APPROVED", "FAILED", "REJECTED").contains(status)) continue;
      boolean success = Set.of("EXECUTED", "APPROVED").contains(status);
      jdbc.update(
          "UPDATE task_plan_step SET status=?,output_json=?::jsonb,error_message=?,pending_ref=NULL"
              + " WHERE id=? AND status='SUSPENDED'",
          success ? "DONE" : "FAILED",
          encode(
              ref[0].equals("gate") && success
                  ? Map.of("approved", true)
                  : Map.of("text", Objects.toString(result.get("result_content"), ""))),
          success ? null : status,
          step.getId());
      wake = true;
    }
    if (wake) snapshots.resumeForDispatch(taskId);
  }

  /** 内部产物也核对步骤尝试，超时后仍在运行的旧 Future 无权保存报告。 */
  @Transactional
  public Map<String, Object> report(StepRunner.StepRunContext context, Map<String, Object> report) {
    lock(context.runContext(), context.step().getPlanId());
    var current =
        jdbc.queryForMap(
            "SELECT status,attempt_token,attempt_deadline FROM task_plan_step WHERE id=? FOR"
                + " UPDATE",
            context.step().getId());
    if (!"RUNNING".equals(current.get("status"))
        || !Objects.equals(context.attemptToken(), current.get("attempt_token"))
        || ((Timestamp) current.get("attempt_deadline")).before(Timestamp.from(Instant.now())))
      throw ApiProblemException.conflict("报告写入尝试已过期");
    jdbc.update(
        "INSERT INTO plan_report(plan_id,owner_id,title,content) VALUES (?,?,?,?::jsonb) ON"
            + " CONFLICT(plan_id) DO NOTHING",
        context.step().getPlanId(),
        context.ownerId(),
        report.get("title"),
        encode(report));
    var row =
        jdbc.queryForMap("SELECT id FROM plan_report WHERE plan_id=?", context.step().getPlanId());
    return Map.of("reportId", row.get("id"), "title", report.get("title"));
  }

  public record Attempt(String token, long timeoutMs) {}

  /** 工具调用前检查步骤尝试；网络调用必须在此短事务返回后执行。 */
  @Transactional
  public void assertAttempt(StepRunner.StepRunContext context) {
    lock(context.runContext(), context.step().getPlanId());
    var row =
        jdbc.queryForMap(
            "SELECT status,attempt_token,attempt_deadline FROM task_plan_step WHERE id=? FOR"
                + " UPDATE",
            context.step().getId());
    if (!"RUNNING".equals(row.get("status"))
        || !Objects.equals(context.attemptToken(), row.get("attempt_token"))
        || ((Timestamp) row.get("attempt_deadline")).before(Timestamp.from(Instant.now())))
      throw ApiProblemException.conflict("工具步骤尝试已过期");
  }
}
