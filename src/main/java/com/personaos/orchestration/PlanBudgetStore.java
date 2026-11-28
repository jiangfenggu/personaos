package com.personaos.orchestration;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 计划预算的唯一记账边界。调用者先锁任务，再由这里锁计划和尝试；不允许持锁等待网络。
 *
 * <p>active_ms 是已结算消耗，RUNNING 尝试预留剩余容量。规划、Runner 与人工批准后的工具调用
 * 使用同一账本；等待审批没有运行尝试，所以不计时。中断恢复按已开始尝试的期限保守计费， 未收到模型用量保留未知，不能把模型失败或崩溃统计为零 token。
 */
@Service
@RequiredArgsConstructor
public class PlanBudgetStore {
  private final JdbcTemplate jdbc;

  /** 必须处于任务/业务写事务内；同一操作仍有活动尝试时拒绝重复预留。 */
  @Transactional(propagation = Propagation.MANDATORY)
  public Reservation reserve(
      long planId,
      String phase,
      String operation,
      String token,
      long maximumMs,
      boolean modelCall) {
    var plan = lock(planId);
    if (!"ACTIVE".equals(plan.get("status"))) return null;
    long remaining = remainingLocked(plan);
    if (remaining <= 0) return null;
    long reserved = Math.min(Math.max(1, maximumMs), remaining);
    var deadline =
        jdbc.queryForObject(
            "INSERT INTO"
                + " plan_execution_attempt(token,plan_id,phase,operation_id,deadline,reserved_ms,model_call)"
                + " VALUES (?,?,?,?,clock_timestamp()+(? * interval '1 millisecond'),?,?) RETURNING"
                + " deadline",
            Timestamp.class,
            token,
            planId,
            phase,
            operation,
            reserved,
            reserved,
            modelCall);
    return new Reservation(token, deadline.toInstant(), reserved);
  }

  /** 以尝试 token 去重结算，迟到结果不能二次扣费或把未知用量覆盖成虚假测量。 */
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean close(long planId, String token, Long input, Long output, String outcome) {
    lock(planId);
    var rows =
        jdbc.queryForList(
            "SELECT * FROM plan_execution_attempt WHERE plan_id=? AND token=? FOR UPDATE",
            planId,
            token);
    if (rows.isEmpty() || !"RUNNING".equals(rows.get(0).get("status"))) return false;
    var attempt = rows.get(0);
    boolean known =
        Boolean.TRUE.equals(attempt.get("model_call"))
            && input != null
            && output != null
            && input >= 0
            && output >= 0;
    Long used =
        jdbc.queryForObject(
            "UPDATE plan_execution_attempt SET"
                + " status='CLOSED',ended_at=clock_timestamp(),used_ms=LEAST(reserved_ms,GREATEST(0,ceil(extract(epoch"
                + " FROM"
                + " (clock_timestamp()-started_at))*1000)::bigint)),input_tokens=?,output_tokens=?,usage_known=?,outcome=?"
                + " WHERE token=? AND status='RUNNING' RETURNING used_ms",
            Long.class,
            known ? input : null,
            known ? output : null,
            known,
            outcome,
            token);
    jdbc.update(
        "UPDATE task_plan SET active_ms=active_ms+?,updated_at=? WHERE id=?",
        used,
        java.time.LocalDateTime.now(),
        planId);
    return true;
  }

  /** 当前任务已由新租约领取；将这个业务操作遗留的尝试结算为未知，随后才能再预留。 */
  @Transactional(propagation = Propagation.MANDATORY)
  public void recover(long planId, String phase, String operation) {
    lock(planId);
    for (String token :
        jdbc.queryForList(
            "SELECT token FROM plan_execution_attempt WHERE plan_id=? AND phase=? AND"
                + " operation_id=? AND status='RUNNING'",
            String.class,
            planId,
            phase,
            operation)) close(planId, token, null, null, "INTERRUPTED");
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public long remaining(long planId) {
    return remainingLocked(lock(planId));
  }

  /** 使用数据库时钟计算实际剩余毫秒，避免审批准备时间被重新发放为完整执行预算。 */
  public long timeout(String token) {
    var values =
        jdbc.queryForList(
            "SELECT GREATEST(0,floor(extract(epoch FROM"
                + " (deadline-clock_timestamp()))*1000)::bigint) AS remaining FROM"
                + " plan_execution_attempt WHERE token=? AND status='RUNNING'",
            token);
    return values.isEmpty() ? 0 : ((Number) values.get(0).get("remaining")).longValue();
  }

  public Map<String, Object> summary(long planId) {
    var result =
        new LinkedHashMap<String, Object>(
            jdbc.queryForMap(
                "SELECT COALESCE(sum(used_ms),0) AS accounted_ms,COALESCE(sum(used_ms) FILTER(WHERE"
                    + " phase='PLANNING'),0) AS planning_ms,COALESCE(sum(used_ms) FILTER(WHERE"
                    + " phase='STEP'),0) AS step_ms,COALESCE(sum(used_ms) FILTER(WHERE"
                    + " phase='TOOL'),0) AS tool_ms,COALESCE(sum(input_tokens),0) AS"
                    + " measured_input_tokens,COALESCE(sum(output_tokens),0) AS"
                    + " measured_output_tokens,count(*) FILTER(WHERE model_call AND NOT"
                    + " usage_known) AS unknown_model_calls,count(*) FILTER(WHERE phase='TOOL') AS"
                    + " external_tool_attempts FROM plan_execution_attempt WHERE plan_id=?",
                planId));
    result.put(
        "accountingVersion",
        jdbc.queryForObject(
            "SELECT accounting_version FROM task_plan WHERE id=?", Integer.class, planId));
    result.put("externalToolCost", "UNKNOWN_UNLESS_REPORTED_BY_PROVIDER");
    return result;
  }

  private Map<String, Object> lock(long planId) {
    return jdbc.queryForMap("SELECT * FROM task_plan WHERE id=? FOR UPDATE", planId);
  }

  private long remainingLocked(Map<String, Object> plan) {
    long reservations =
        jdbc.queryForObject(
            "SELECT COALESCE(sum(reserved_ms),0) FROM plan_execution_attempt WHERE plan_id=? AND"
                + " status='RUNNING'",
            Long.class,
            plan.get("id"));
    return Math.max(
        0,
        ((Number) plan.get("budget_ms")).longValue()
            - ((Number) plan.get("active_ms")).longValue()
            - reservations);
  }

  public record Reservation(String token, Instant deadline, long reservedMs) {
    public long remainingMs() {
      return Math.max(0, Duration.between(Instant.now(), deadline).toMillis());
    }
  }
}
