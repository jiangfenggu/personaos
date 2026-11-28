package com.personaos.runtime.controller;

import com.personaos.config.RuntimeProperties;
import com.personaos.security.AdminHttpGuard;
import java.util.*;
import javax.sql.DataSource;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

/** 存活不等于就绪；Redis 失败时明确显示数据库调度是否仍能恢复任务。诊断详情需要管理令牌。 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class OperationsController {
  private final AdminHttpGuard guard;
  private final DataSource dataSource;
  private final JdbcTemplate jdbc;
  private final StringRedisTemplate redis;
  private final RuntimeProperties runtime;

  @GetMapping("/health/live")
  public Map<String, Object> live() {
    return Map.of("status", "UP");
  }

  @GetMapping("/health/readiness")
  public ResponseEntity<Map<String, Object>> ready() {
    boolean ready = database();
    return ResponseEntity.status(ready ? 200 : 503).body(Map.of("status", ready ? "UP" : "DOWN"));
  }

  @GetMapping("/operations/health")
  public Map<String, Object> health(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token) {
    guard.require(token);
    boolean db = database(), cache = false;
    try (var connection = redis.getConnectionFactory().getConnection()) {
      cache = "PONG".equals(connection.ping());
    } catch (Exception ignored) {
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("database", db ? "UP" : "DOWN");
    result.put("redis", cache ? "UP" : "DEGRADED");
    result.put("workerEnabled", runtime.getWorker().isEnabled());
    result.put("dispatcherEnabled", runtime.getDispatcher().isEnabled());
    result.put("ready", db);
    result.put("redisRecoveryAvailable", db && runtime.getDispatcher().isEnabled());
    if (db) {
      result.put(
          "taskCounts",
          jdbc.queryForList(
              "SELECT status,count(*) AS count FROM task_snapshot GROUP BY status ORDER BY"
                  + " status"));
      result.put(
          "unknownToolResults",
          jdbc.queryForObject(
              "SELECT count(*) FROM pending_tool_call WHERE status='UNCERTAIN'", Long.class));
      result.put(
          "unknownDraftResults",
          jdbc.queryForObject(
              "SELECT count(*) FROM draft_message WHERE status='SEND_UNCERTAIN'", Long.class));
    }
    return result;
  }

  /** 清理仅提供数量预览；恢复、审批、幂等键和审计事实默认保留，不以定时删除换取“干净”状态。 */
  @GetMapping("/operations/retention-preview")
  public Map<String, Object> retention(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token) {
    guard.require(token);
    return Map.of(
        "mode",
        "PREVIEW_ONLY",
        "diagnosticAgeDays",
        90,
        "terminalRunsOlderThan90Days",
        jdbc.queryForObject(
            "SELECT count(*) FROM task_run r JOIN task_snapshot t ON r.task_id=t.task_id WHERE"
                + " t.status IN ('DONE','FAILED','ARCHIVED') AND"
                + " r.ended_at<CURRENT_TIMESTAMP-INTERVAL '90 days'",
            Long.class),
        "protected",
        List.of(
            "pending approvals",
            "unknown results",
            "task submission keys",
            "audit records",
            "active recovery state"));
  }

  private boolean database() {
    try (var connection = dataSource.getConnection()) {
      return connection.isValid(2);
    } catch (Exception e) {
      return false;
    }
  }
}
