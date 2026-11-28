package com.personaos.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.approval.risk.RiskReviewService;
import com.personaos.infra.ApiProblemException;
import com.personaos.mcp.McpTool;
import com.personaos.memory.longterm.service.MemorySimilarityCalculator;
import com.personaos.orchestration.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 从已提交计划终态学习，而不是在进程内回调里计数。outbox 行锁和 processed 标志与聚合共事务，重启不重复加分。
 * 经验与模型训练不同：这里保存经过人工确认的声明式流程模板，不修改模型权重。
 */
@Service
@RequiredArgsConstructor
public class ExecutionLearningService {
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final DagValidator validator;
  private final MemorySimilarityCalculator similarity;
  private final ExperienceContract contract;

  /**
   * 消费一条计划终态。先锁 outbox，再聚合路径统计，最后标记 processed；三步不能分开提交。
   *
   * @param planId 已存在终态 outbox 的计划 ID
   * @throws IllegalStateException 持久路径无法解析；保留未处理记录供排障，不吞异常假称学习成功
   */
  @Transactional
  public void collect(long planId) {
    var pending =
        jdbc.queryForList(
            "SELECT * FROM plan_experience_outbox WHERE plan_id=? AND processed=false FOR UPDATE",
            planId);
    if (pending.isEmpty()) return;
    var plan = jdbc.queryForMap("SELECT * FROM task_plan WHERE id=?", planId);
    String type = String.valueOf(pending.get(0).get("task_type"));
    if (plan.get("definition") == null) {
      jdbc.update("UPDATE plan_experience_outbox SET processed=true WHERE plan_id=?", planId);
      return;
    }
    try {
      var definition = json.readValue(String.valueOf(plan.get("definition")), DagDefinition.class);
      if (definition.nodes().size() >= 3
          && !Set.of("SOCIAL_REPLY", "OWNER_COMMAND").contains(type)) {
        String goal = String.valueOf(plan.get("goal"));
        var assessment = contract.assess(definition, goal);
        boolean reusable = assessment.reusable();
        String path = assessment.persistedPath();
        String hash = RiskReviewService.fingerprint(contract.canonical(definition));
        String goalHash = RiskReviewService.fingerprint(goal);
        String safeGoal = contract.containsSecret(goal) ? "[private goal omitted]" : goal;
        boolean success = Boolean.TRUE.equals(pending.get(0).get("success"));
        long duration = ((Number) plan.get("active_ms")).longValue();
        var usage =
            jdbc.queryForMap(
                "SELECT COALESCE(sum(input_tokens+output_tokens),0) AS"
                    + " total,COALESCE(bool_or(model_call AND NOT usage_known),false) AS unknown"
                    + " FROM plan_execution_attempt WHERE plan_id=?",
                planId);
        boolean completeAccounting = Integer.valueOf(2).equals(plan.get("accounting_version"));
        Long tokenUsed =
            completeAccounting && !Boolean.TRUE.equals(usage.get("unknown"))
                ? ((Number) usage.get("total")).longValue()
                : null;
        jdbc.update(
            "INSERT INTO"
                + " procedural_memory(task_type,task_goal_summary,execution_path,step_count,success,confidence_score,duration_ms,token_used,owner_id,schema_version,path_hash,reusable,success_count,failure_count,total_duration_ms,semantics_version,goal_hash,reuse_note)"
                + " VALUES (?,?,?::jsonb,?,?,?,?,NULL,?,2,?,?,?,?,?,2,?,?) ON"
                + " CONFLICT(owner_id,task_type,goal_hash,path_hash) WHERE path_hash IS NOT NULL"
                + " AND goal_hash IS NOT NULL DO UPDATE SET "
                + "success=EXCLUDED.success,success_count=procedural_memory.success_count+EXCLUDED.success_count,"
                + "failure_count=procedural_memory.failure_count+EXCLUDED.failure_count,total_duration_ms=procedural_memory.total_duration_ms+EXCLUDED.total_duration_ms,"
                + "duration_ms=(procedural_memory.total_duration_ms+EXCLUDED.total_duration_ms)/(procedural_memory.success_count+procedural_memory.failure_count+1),"
                + "confidence_score=(procedural_memory.success_count+EXCLUDED.success_count+1.0)/(procedural_memory.success_count+procedural_memory.failure_count+3.0),version=procedural_memory.version+1",
            type,
            safeGoal,
            path,
            definition.nodes().size(),
            success,
            success ? 0.67 : 0.33,
            duration,
            plan.get("owner_id"),
            hash,
            reusable,
            success ? 1 : 0,
            success ? 0 : 1,
            duration,
            goalHash,
            assessment.reason());
        if (tokenUsed != null)
          jdbc.update(
              "UPDATE procedural_memory SET"
                  + " measured_token_sum=measured_token_sum+?,measured_run_count=measured_run_count+1,token_used=LEAST(2147483647,(measured_token_sum+?)/(measured_run_count+1))"
                  + " WHERE owner_id=? AND task_type=? AND goal_hash=? AND path_hash=?",
              tokenUsed,
              tokenUsed,
              plan.get("owner_id"),
              type,
              goalHash,
              hash);
      }
      jdbc.update("UPDATE plan_experience_outbox SET processed=true WHERE plan_id=?", planId);
    } catch (java.io.IOException e) {
      throw new IllegalStateException("cannot decode committed plan", e);
    }
  }

  /**
   * 推荐同域、已确认、格式兼容且相关的成功路径。没有目标或相似度不足返回 null。
   *
   * @param owner 来自服务端执行上下文，不能从模型输出接收
   * @param type 当前任务类型
   * @param goal 用于相关性匹配的本次目标
   * @param tools 当前可发现且策略允许的工具目录
   * @return 来源 ID 和可执行定义，或空以触发静态/模型回退
   */
  public Recommendation recommend(String owner, String type, String goal, List<McpTool> tools) {
    if (goal == null || goal.isBlank()) return null;
    Recommendation best = null;
    double score = -1;
    for (var row :
        jdbc.queryForList(
            "SELECT * FROM procedural_memory WHERE owner_id=? AND task_type=? AND schema_version=2"
                + " AND semantics_version=2 AND confirmed=true AND reusable=true AND success=true"
                + " ORDER BY confidence_score DESC,id LIMIT 20",
            owner,
            type)) {
      double match = similarity.similarity(goal, String.valueOf(row.get("task_goal_summary")));
      if (!Double.isFinite(match) || match < 0.5) continue;
      try {
        var definition = validator.parse(String.valueOf(row.get("execution_path")), tools);
        validator.validateGoal(definition, goal);
        if (!contract.assess(definition, String.valueOf(row.get("task_goal_summary"))).reusable())
          continue;
        double candidate = 0.7 * match + 0.3 * ((Number) row.get("confidence_score")).doubleValue();
        if (candidate > score) {
          score = candidate;
          best = new Recommendation(((Number) row.get("id")).longValue(), definition);
        }
      } catch (RuntimeException ignored) {
        /* Old/invalid capabilities are observations, never executable fallback. */
      }
    }
    return best;
  }

  public List<Map<String, Object>> list(String owner, Long before, int limit) {
    return jdbc.queryForList(
        "SELECT * FROM procedural_memory WHERE owner_id=? AND (?::bigint IS NULL OR id<?) ORDER BY"
            + " id DESC LIMIT ?",
        owner,
        before,
        before,
        Math.max(1, Math.min(limit, 100)));
  }

  @Transactional
  public void confirm(String owner, long id, long version, boolean approved) {
    var rows =
        jdbc.queryForList(
            "SELECT * FROM procedural_memory WHERE id=? AND owner_id=? FOR UPDATE", id, owner);
    if (rows.isEmpty()) throw ApiProblemException.missing("经验不存在");
    var row = rows.get(0);
    if (((Number) row.get("version")).longValue() != version)
      throw ApiProblemException.conflict("经验版本已改变");
    if (approved
        && (!Boolean.TRUE.equals(row.get("success"))
            || !Boolean.TRUE.equals(row.get("reusable"))
            || !Integer.valueOf(2).equals(row.get("semantics_version"))))
      throw ApiProblemException.invalid("失败或含未参数化工具的观察路径不能批准复用");
    if (approved) {
      var definition = validator.parse(String.valueOf(row.get("execution_path")), List.of());
      if (!contract.assess(definition, String.valueOf(row.get("task_goal_summary"))).reusable())
        throw ApiProblemException.invalid("路径不满足保留语义的复用契约");
    }
    jdbc.update(
        "UPDATE procedural_memory SET confirmed=?,version=version+1 WHERE id=?", approved, id);
  }

  public record Recommendation(long id, DagDefinition definition) {}
}
