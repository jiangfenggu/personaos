package com.personaos.research;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.config.ProactiveProperties;
import com.personaos.infra.ApiProblemException;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.runtime.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 主动建议是待确认数据。接受与创建 READY 任务同事务；调度信号缺失由 Dispatcher 补偿。 */
@Service
@RequiredArgsConstructor
public class ProactiveSuggestionStore {
  private final JdbcTemplate jdbc;
  private final OwnerIdentityService owners;
  private final ProactiveProperties config;
  private final TaskSnapshotStore snapshots;
  private final ObjectMapper json;

  /**
   * 在主人域的事务锁下应用每日限额和冷却。扫描器可并发或重启，去重键仍只产生一条建议。 网络采集必须在调用本方法前完成，避免持锁等待订阅源。
   *
   * @return 本次新建为 true，因配额/冷却/重复被跳过为 false
   */
  @Transactional
  public boolean propose(
      String kind, String key, String title, String goal, Map<String, Object> evidence) {
    String owner = owners.ownerKey();
    jdbc.queryForObject(
        "SELECT pg_advisory_xact_lock(hashtextextended(?,0))", Object.class, "suggestion:" + owner);
    Integer today =
        jdbc.queryForObject(
            "SELECT count(*) FROM proactive_suggestion WHERE owner_id=? AND"
                + " created_at>=CURRENT_DATE",
            Integer.class,
            owner);
    if (today >= Math.max(0, Math.min(config.getDailyLimit(), 100))) return false;
    if (Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM proactive_suggestion WHERE owner_id=? AND"
                + " evidence->>'cooldownKey'=? AND created_at>CURRENT_TIMESTAMP-(? * INTERVAL '1"
                + " day'))",
            Boolean.class,
            owner,
            key,
            Math.max(1, config.getCooldownDays())))) return false;
    var payload = new LinkedHashMap<>(evidence);
    payload.put("cooldownKey", key);
    String dedupe =
        com.personaos.approval.risk.RiskReviewService.fingerprint(key + ":" + LocalDate.now());
    return jdbc.update(
            "INSERT INTO proactive_suggestion(owner_id,kind,dedupe_key,title,goal,evidence) VALUES"
                + " (?,?,?,?,?,?::jsonb) ON CONFLICT DO NOTHING",
            owner,
            kind,
            dedupe,
            title,
            goal,
            encode(payload))
        == 1;
  }

  /** 接受建议只创建持久目标任务；计划还需审核，工具写入还需独立批准。同结论重试返回原 taskId。 */
  @Transactional
  public Map<String, Object> decide(long id, long version, String decision) {
    if (!Set.of("ACCEPTED", "DISMISSED").contains(decision))
      throw ApiProblemException.invalid("建议处理结论无效");
    var rows =
        jdbc.queryForList(
            "SELECT * FROM proactive_suggestion WHERE id=? AND owner_id=? FOR UPDATE",
            id,
            owners.ownerKey());
    if (rows.isEmpty()) throw ApiProblemException.missing("建议不存在");
    var row = rows.get(0);
    if (decision.equals(row.get("status"))) return view(row);
    if (!"PENDING".equals(row.get("status"))
        || ((Number) row.get("version")).longValue() != version)
      throw ApiProblemException.conflict("建议已处理或版本改变");
    String taskId = null;
    if ("ACCEPTED".equals(decision)) {
      taskId = UUID.randomUUID().toString();
      snapshots.save(
          TaskState.builder()
              .taskId(taskId)
              .taskType(TaskTypes.GOAL_EXECUTION)
              .status(TaskStatus.QUEUED)
              .currentStep(TaskStep.QUEUED)
              .priority(3)
              .retryCount(0)
              .content(String.valueOf(row.get("goal")))
              .payload(encode(Map.of("goal", row.get("goal"), "suggestionId", id)))
              .createdAt(LocalDateTime.now())
              .updatedAt(LocalDateTime.now())
              .build());
      snapshots.markReady(taskId, "owner accepted proactive suggestion");
    }
    jdbc.update(
        "UPDATE proactive_suggestion SET"
            + " status=?,version=version+1,task_id=?,decided_at=CURRENT_TIMESTAMP WHERE id=?",
        decision,
        taskId,
        id);
    return view(jdbc.queryForMap("SELECT * FROM proactive_suggestion WHERE id=?", id));
  }

  public List<Map<String, Object>> list(Long before, int limit) {
    return jdbc
        .queryForList(
            "SELECT * FROM proactive_suggestion WHERE owner_id=? AND (?::bigint IS NULL OR id<?)"
                + " ORDER BY id DESC LIMIT ?",
            owners.ownerKey(),
            before,
            before,
            Math.max(1, Math.min(limit, 100)))
        .stream()
        .map(this::view)
        .toList();
  }

  public List<Map<String, Object>> contacts() {
    var rows =
        jdbc.queryForList(
            "SELECT w.*,max(c.received_at) AS last_interaction,count(c.id) FILTER (WHERE"
                + " c.received_at>=CURRENT_TIMESTAMP-INTERVAL '30 days') AS interactions_30d FROM"
                + " contact_watch w LEFT JOIN chat_message c ON c.owner_id=w.owner_id AND"
                + " c.subject_type=w.subject_type AND c.subject_id=w.subject_id WHERE w.owner_id=?"
                + " GROUP BY w.id ORDER BY w.id",
            owners.ownerKey());
    for (var row : rows) {
      Object last = row.get("last_interaction");
      row.put(
          "heat",
          last == null
              ? null
              : heat(((java.sql.Timestamp) last).toLocalDateTime(), LocalDateTime.now()));
      row.put("heat_formula", "recency-exp-30d-v1");
    }
    return rows;
  }

  public void watch(String type, String subject, String name, boolean enabled) {
    if (!Set.of("CONTACT", "GROUP").contains(type)
        || subject == null
        || subject.isBlank()
        || subject.length() > 128
        || name == null
        || name.isBlank()
        || name.length() > 200) throw ApiProblemException.invalid("关注主体无效");
    jdbc.update(
        "INSERT INTO contact_watch(owner_id,subject_type,subject_id,display_name,enabled) VALUES"
            + " (?,?,?,?,?) ON CONFLICT(owner_id,subject_type,subject_id) DO UPDATE SET"
            + " display_name=EXCLUDED.display_name,enabled=EXCLUDED.enabled",
        owners.ownerKey(),
        type,
        subject,
        name,
        enabled);
  }

  public static int heat(LocalDateTime last, LocalDateTime now) {
    double days = Math.max(0, Duration.between(last, now).toSeconds() / 86400.0);
    return (int) Math.round(100 * Math.exp(-days / 30));
  }

  private Map<String, Object> view(Map<String, Object> row) {
    var copy = new LinkedHashMap<>(row);
    copy.put("evidence", Objects.toString(copy.get("evidence"), "{}"));
    return copy;
  }

  private String encode(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (Exception e) {
      throw new IllegalArgumentException(e);
    }
  }
}
