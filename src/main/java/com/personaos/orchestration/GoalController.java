package com.personaos.orchestration;

import com.personaos.infra.ApiProblemException;
import com.personaos.memory.ExecutionLearningService;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.runtime.*;
import com.personaos.security.AdminHttpGuard;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

/** 目标、计划和经验的管理面；任务接收成功与计划执行成功是两个不同结果。 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class GoalController {
  private final AdminHttpGuard guard;
  private final TaskQueue queue;
  private final PlanV2Store plans;
  private final ExecutionLearningService learning;
  private final OwnerIdentityService owner;
  private final JdbcTemplate jdbc;

  @PostMapping("/goals")
  public Map<String, Object> goal(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @Valid @RequestBody Goal input) {
    guard.require(token);
    return Map.of(
        "taskId",
        queue.submitSystemTask(
            TaskTypes.GOAL_EXECUTION,
            queue.toJson(Map.of("goal", input.goal().trim())),
            3,
            "console:goal",
            key));
  }

  @GetMapping("/tasks/{taskId}/plan")
  public Map<String, Object> plan(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable String taskId) {
    guard.require(token);
    var plan = plans.find(taskId);
    if (plan == null) throw ApiProblemException.missing("任务尚无计划");
    long id = ((Number) plan.get("id")).longValue();
    var result = new LinkedHashMap<>(plan);
    if (((Number) plan.get("schema_version")).intValue() == 2 && plan.get("definition") != null)
      result.put("definition", plans.definition(plan));
    result.remove("planning_response");
    result.put("budget", plans.budget(id));
    result.put("steps", plans.steps(id));
    result.put(
        "approvals",
        jdbc.queryForList("SELECT * FROM plan_approval WHERE plan_id=? ORDER BY id", id));
    result.put(
        "reports",
        jdbc.queryForList(
            "SELECT id,title,created_at,content::text AS content FROM plan_report WHERE plan_id=?",
            id));
    return result;
  }

  @GetMapping("/plans/approvals")
  public List<Map<String, Object>> approvals(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token) {
    guard.require(token);
    return jdbc.queryForList(
        "SELECT a.*,p.task_id,p.goal FROM plan_approval a JOIN task_plan p ON p.id=a.plan_id WHERE"
            + " a.status='PENDING' AND p.status='ACTIVE' ORDER BY a.id LIMIT 100");
  }

  @PostMapping("/plans/approvals/{id}/decisions")
  public Map<String, Object> decide(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable long id,
      @Valid @RequestBody Decision input) {
    guard.require(token);
    return plans.decide(id, input.version(), input.decision(), input.note());
  }

  @GetMapping("/experiences")
  public List<Map<String, Object>> experiences(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) Long before,
      @RequestParam(defaultValue = "50") int limit) {
    guard.require(token);
    return learning.list(ownerId(), before, limit);
  }

  @PostMapping("/experiences/{id}/decisions")
  public Map<String, Object> confirm(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable long id,
      @Valid @RequestBody Decision input) {
    guard.require(token);
    if (!Set.of("APPROVED", "REJECTED").contains(input.decision()))
      throw ApiProblemException.invalid("结论无效");
    learning.confirm(ownerId(), id, input.version(), "APPROVED".equals(input.decision()));
    return Map.of("updated", true);
  }

  private String ownerId() {
    String id = owner.ownerIdFor(owner.defaultChannel());
    return id == null || id.isBlank() ? "default-owner" : id;
  }

  public record Goal(@NotBlank @Size(max = 4000) String goal) {}

  public record Decision(
      @Min(1) long version, @NotBlank String decision, @Size(max = 2000) String note) {}
}
