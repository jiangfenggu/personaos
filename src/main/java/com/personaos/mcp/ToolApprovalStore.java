package com.personaos.mcp;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * MCP 审批状态的事务边界：条件更新与不可变状态历史必须同时提交。
 *
 * <p>此处不执行网络请求。PREPARING 超时可以回到 PENDING；EXECUTING 超时只能进入 UNCERTAIN。每个更新同时核对执行
 * token，旧线程不能完成已被核对或重开的尝试。
 */
@Service
@RequiredArgsConstructor
public class ToolApprovalStore {
  private final PendingToolCallMapper mapper;
  private org.springframework.jdbc.core.JdbcTemplate jdbc;
  private com.personaos.runtime.TaskSnapshotStore snapshots;
  private com.personaos.orchestration.PlanBudgetStore budgets;

  /** 完整生产构造器绑定任务/步骤生命周期；旧构造器仅保留既有状态机隔离测试。 */
  @org.springframework.beans.factory.annotation.Autowired
  public ToolApprovalStore(
      PendingToolCallMapper mapper,
      org.springframework.jdbc.core.JdbcTemplate jdbc,
      com.personaos.runtime.TaskSnapshotStore snapshots,
      com.personaos.orchestration.PlanBudgetStore budgets) {
    this.mapper = mapper;
    this.jdbc = jdbc;
    this.snapshots = snapshots;
    this.budgets = budgets;
  }

  private static final Set<String> TERMINAL = Set.of("EXECUTED", "FAILED", "REJECTED");
  private static final Map<String, Set<String>> TRANSITIONS =
      Map.of(
          "PENDING", Set.of("REJECTED"),
          "PREPARING", Set.of("PENDING", "FAILED"),
          "EXECUTING", Set.of("EXECUTED", "FAILED", "UNCERTAIN"),
          "UNCERTAIN", Set.of("PENDING", "EXECUTED", "FAILED"));

  /**
   * 创建或复用同一业务步骤的审批；同 key 改变参数必须拒绝，不能偷换已批准内容。
   *
   * @param pending 已规范化参数和 requestKey 的候选记录
   * @return 持久化记录及是否本次新建
   */
  @Transactional
  public Requested request(PendingToolCall pending) {
    if (jdbc != null
        && pending.getAgentName() != null
        && pending.getAgentName().startsWith("plan-step:")) {
      long stepId;
      try {
        stepId = Long.parseLong(pending.getAgentName().substring(10));
      } catch (Exception e) {
        throw new IllegalArgumentException("invalid plan step identity");
      }
      snapshots.lockForBusiness(pending.getTaskId());
      var rows =
          jdbc.queryForList(
              "SELECT s.id FROM task_plan_step s JOIN task_plan p ON p.id=s.plan_id JOIN"
                  + " task_snapshot t ON t.task_id=p.task_id WHERE s.id=? AND p.task_id=? AND"
                  + " p.status='ACTIVE' AND p.approval_status='APPROVED' AND t.status='RUNNING' AND"
                  + " t.lease_expires_at>CURRENT_TIMESTAMP AND s.status='RUNNING' AND"
                  + " s.attempt_deadline>CURRENT_TIMESTAMP FOR UPDATE OF s",
              stepId,
              pending.getTaskId());
      if (rows.isEmpty())
        throw new IllegalArgumentException("plan step no longer permits tool approval");
      pending.setPlanStepId(stepId);
    }
    if (mapper.insertIfAbsent(pending) == 1) {
      if (jdbc != null && pending.getPlanStepId() != null)
        jdbc.update(
            "UPDATE pending_tool_call SET plan_step_id=? WHERE id=?",
            pending.getPlanStepId(),
            pending.getId());
      mapper.recordTransition(pending.getId(), null, "PENDING", null, "approval requested");
      return new Requested(pending, true);
    }
    PendingToolCall existing = mapper.findByRequestKey(pending.getRequestKey());
    if (existing == null
        || !Objects.equals(existing.getToolName(), pending.getToolName())
        || !Objects.equals(existing.getArgumentsJson(), pending.getArgumentsJson())) {
      throw new IllegalArgumentException(
          "MCP operation key already belongs to different tool arguments");
    }
    return new Requested(existing, false);
  }

  /** 审批对象创建和本次任务/步骤尝试校验共事务；不能先读租约再在另一个提交中写审批。 */
  @Transactional
  public Requested requestClaimed(
      PendingToolCall pending,
      com.personaos.agent.TaskRunContext context,
      Long stepId,
      String attemptToken) {
    snapshots.requireActiveClaim(context.taskId(), context.leaseOwner());
    if (stepId != null
        && !Boolean.TRUE.equals(
            jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM task_plan_step WHERE id=? AND status='RUNNING' AND"
                    + " attempt_token=? AND attempt_deadline>CURRENT_TIMESTAMP)",
                Boolean.class,
                stepId,
                attemptToken)))
      throw new IllegalArgumentException("plan step attempt no longer owns approval creation");
    return request(pending);
  }

  /**
   * 原子领取准备阶段，不授予外发权限。
   *
   * @param id 审批 ID
   * @param token 本次尝试唯一标识
   * @param deadline 准备租期
   * @return 抢占成功为 true
   */
  @Transactional
  public boolean reserve(Long id, String token, LocalDateTime deadline) {
    if (!planMayDispatch(id)) return false;
    if (mapper.reserve(id, token, deadline) != 1) return false;
    mapper.recordTransition(id, "PENDING", "PREPARING", token, "approved by owner");
    return true;
  }

  /**
   * 持久化跨越外发边界；此后任何不明确的失败都不能自动重试。
   *
   * @param id 审批 ID
   * @param token 本次尝试标识
   * @param deadline 执行租期
   * @return 有效准备租约仍属于本次尝试时为 true
   */
  @Transactional
  public boolean begin(Long id, String token, LocalDateTime deadline) {
    if (!planMayDispatch(id)) return false;
    if (budgets != null) {
      PendingToolCall pending = mapper.selectById(id);
      if (pending != null && pending.getPlanStepId() != null) {
        Long planId =
            jdbc.queryForObject(
                "SELECT plan_id FROM task_plan_step WHERE id=?",
                Long.class,
                pending.getPlanStepId());
        budgets.remaining(planId);
        pending = mapper.lockById(id);
        if (pending == null
            || !"PREPARING".equals(pending.getStatus())
            || !Objects.equals(token, pending.getExecutionToken())
            || pending.getExecutionDeadline() == null
            || pending.getExecutionDeadline().isBefore(LocalDateTime.now())) return false;
        long maximum =
            Math.max(1, java.time.Duration.between(LocalDateTime.now(), deadline).toMillis());
        var reservation =
            budgets.reserve(
                planId, "TOOL", String.valueOf(id), token, Math.min(45000, maximum), false);
        if (reservation == null) {
          if (mapper.transition(
                  id,
                  token,
                  "PREPARING",
                  "FAILED",
                  null,
                  "plan execution budget exhausted",
                  true,
                  false,
                  LocalDateTime.now())
              == 1)
            mapper.recordTransition(
                id, "PREPARING", "FAILED", token, "plan execution budget exhausted");
          return false;
        }
        deadline = java.sql.Timestamp.from(reservation.deadline()).toLocalDateTime();
      }
    }
    if (mapper.beginExecution(id, token, deadline, LocalDateTime.now()) != 1) {
      if (budgets != null
          && mapper.selectById(id) != null
          && mapper.selectById(id).getPlanStepId() != null)
        throw new IllegalStateException("tool attempt changed during budget reservation");
      return false;
    }
    mapper.recordTransition(id, "PREPARING", "EXECUTING", token, "tool dispatch boundary");
    return true;
  }

  /**
   * 提交明确结果或主人核对结论；过期尝试不允许提交。
   *
   * @param id 审批 ID
   * @param token 尝试标识，拒绝从未执行的旧记录时可以为空
   * @param expected 预期状态
   * @param target 目标状态
   * @param result 工具输出或核对后的输出
   * @param note 状态原因或核对依据
   * @return 条件更新成功为 true
   */
  @Transactional
  public boolean settle(
      Long id, String token, String expected, String target, String result, String note) {
    return change(id, token, expected, target, result, note, false);
  }

  /**
   * 回收超时尝试；读取后状态已改变时安全跳过。
   *
   * @param pending 扫描得到的候选记录
   * @return 成功回收为 true
   */
  @Transactional
  public boolean expire(PendingToolCall pending) {
    String target = "PREPARING".equals(pending.getStatus()) ? "PENDING" : "UNCERTAIN";
    return change(
        pending.getId(),
        pending.getExecutionToken(),
        pending.getStatus(),
        target,
        null,
        "attempt expired; external outcome must not be inferred",
        true);
  }

  private boolean change(
      Long id,
      String token,
      String expected,
      String target,
      String result,
      String note,
      boolean expired) {
    Long planId = null;
    if (budgets != null) {
      PendingToolCall pending = mapper.selectById(id);
      if (pending != null && pending.getPlanStepId() != null) {
        snapshots.lockForBusiness(pending.getTaskId());
        planId =
            jdbc.queryForObject(
                "SELECT plan_id FROM task_plan_step WHERE id=?",
                Long.class,
                pending.getPlanStepId());
        budgets.remaining(planId); // Same task -> plan -> pending lock order as dispatch.
      }
    }
    if (!TRANSITIONS.getOrDefault(expected, Set.of()).contains(target)) {
      throw new IllegalArgumentException(
          "Illegal tool approval transition: " + expected + " -> " + target);
    }
    if (mapper.transition(
            id,
            token,
            expected,
            target,
            result,
            note,
            TERMINAL.contains(target),
            expired,
            LocalDateTime.now())
        != 1) return false;
    mapper.recordTransition(id, expected, target, token, note);
    if (planId != null && "EXECUTING".equals(expected))
      budgets.close(planId, token, null, null, target);
    return true;
  }

  /** 剩余执行时间已经持久化；审批等待与准备阶段不计入工具运行时间。 */
  public long executionTimeout(Long id, String token) {
    if (budgets == null) return 45000;
    PendingToolCall pending = mapper.selectById(id);
    return pending == null || pending.getPlanStepId() == null ? 45000 : budgets.timeout(token);
  }

  /** 创建结果，供调用方只对新记录发送一次通知。 */
  public record Requested(PendingToolCall pending, boolean created) {}

  private boolean planMayDispatch(Long id) {
    if (jdbc == null) return true;
    PendingToolCall pending = mapper.selectById(id);
    if (pending == null) return false;
    if (pending.getPlanStepId() == null) return true;
    var task = snapshots.lockForBusiness(pending.getTaskId());
    if (task == null
        || !Set.of(
                com.personaos.runtime.TaskStatus.RUNNING,
                com.personaos.runtime.TaskStatus.SUSPENDED,
                com.personaos.runtime.TaskStatus.READY)
            .contains(task.getStatus())) return false;
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM task_plan_step s JOIN task_plan p ON p.id=s.plan_id WHERE"
                + " s.id=? AND p.task_id=? AND p.status='ACTIVE' AND p.approval_status='APPROVED'"
                + " AND (s.status='SUSPENDED' OR (s.status='RUNNING' AND"
                + " s.attempt_deadline>CURRENT_TIMESTAMP)))",
            Boolean.class,
            pending.getPlanStepId(),
            pending.getTaskId()));
  }
}
