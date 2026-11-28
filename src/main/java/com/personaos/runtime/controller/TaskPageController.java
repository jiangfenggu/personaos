package com.personaos.runtime.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.agent.AgentWorker;
import com.personaos.agent.TaskRunContext;
import com.personaos.infra.ApiProblemException;
import com.personaos.security.AdminHttpGuard;
import java.time.LocalDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

/** 服务端游标分页：固定 created_at/task_id 排序，新增记录不会导致后一页重复或丢失。 */
@RestController
@RequestMapping("/api/task-pages")
@RequiredArgsConstructor
public class TaskPageController {
  private final AdminHttpGuard guard;
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final List<AgentWorker> agents;

  @GetMapping
  public Map<String, Object> page(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) String cursor,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String taskType,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "50") int limit) {
    guard.require(token);
    int size = Math.max(1, Math.min(limit, 100));
    LocalDateTime time = null;
    String id = null;
    if (cursor != null)
      try {
        if (cursor.length() > 512) throw new IllegalArgumentException();
        var parts = json.readTree(Base64.getUrlDecoder().decode(cursor));
        time = LocalDateTime.parse(parts.get(0).asText());
        id = parts.get(1).asText();
        if (id.length() > 64) throw new IllegalArgumentException();
      } catch (Exception e) {
        throw ApiProblemException.invalid("任务游标无效");
      }
    var rows =
        jdbc.queryForList(
            "SELECT s.*,r.agent_name,p.risk AS audited_risk FROM task_snapshot s LEFT JOIN"
                + " LATERAL(SELECT agent_name FROM task_run WHERE task_id=s.task_id ORDER BY"
                + " started_at DESC LIMIT 1) r ON true LEFT JOIN LATERAL(SELECT risk FROM"
                + " pending_tool_call WHERE task_id=s.task_id ORDER BY id DESC LIMIT 1) p ON true"
                + " WHERE (?::timestamp IS NULL OR (s.created_at,s.task_id)<(?,?)) AND (?::text IS"
                + " NULL OR s.status=?) AND (?::text IS NULL OR s.task_type=?) AND (?::text IS NULL"
                + " OR COALESCE(s.content,'') ILIKE ?) ORDER BY s.created_at DESC,s.task_id DESC"
                + " LIMIT ?",
            time,
            time,
            id,
            status,
            status,
            taskType,
            taskType,
            q,
            q == null ? null : "%" + q + "%",
            size + 1);
    String next = null;
    if (rows.size() > size) {
      rows = new ArrayList<>(rows.subList(0, size));
      var last = rows.get(rows.size() - 1);
      try {
        next =
            Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                    json.writeValueAsBytes(
                        List.of(
                            ((java.sql.Timestamp) last.get("created_at"))
                                .toLocalDateTime()
                                .toString(),
                            last.get("task_id"))));
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }
    var result = new LinkedHashMap<String, Object>();
    result.put("items", rows.stream().map(this::view).toList());
    result.put("nextCursor", next);
    return result;
  }

  private Map<String, Object> view(Map<String, Object> row) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (String field :
        List.of(
            "task_id",
            "task_type",
            "status",
            "current_step",
            "from_id",
            "from_name",
            "content",
            "draft_id",
            "error_message",
            "created_at",
            "updated_at")) {
      StringBuilder key = new StringBuilder();
      boolean upper = false;
      for (char c : field.toCharArray()) {
        if (c == '_') {
          upper = true;
          continue;
        }
        key.append(upper ? Character.toUpperCase(c) : c);
        upper = false;
      }
      out.put(key.toString(), row.get(field));
    }
    String type = String.valueOf(row.get("task_type")),
        payload = Objects.toString(row.get("payload"), "{}");
    var matched =
        agents.stream()
            .filter(
                a ->
                    a.supports(
                        new TaskRunContext(String.valueOf(row.get("task_id")), type, payload, 0)))
            .findFirst();
    out.put(
        "agentName",
        row.get("agent_name") != null
            ? row.get("agent_name")
            : matched.map(AgentWorker::agentName).orElse("unknown"));
    String risk =
        row.get("audited_risk") != null
            ? String.valueOf(row.get("audited_risk"))
            : matched.map(a -> a.descriptor().defaultRisk().name()).orElse("UNKNOWN");
    if ("RISK_REVIEW".equals(row.get("current_step"))) risk = "L4_DANGEROUS";
    out.put("riskLevel", risk);
    out.put(
        "riskSource",
        row.get("audited_risk") != null
            ? "tool-audit"
            : "RISK_REVIEW".equals(row.get("current_step")) ? "cognition" : "agent-policy");
    out.put(
        "risk",
        risk.startsWith("L4") || risk.startsWith("L3")
            ? "high"
            : risk.startsWith("L2") ? "medium" : risk.equals("UNKNOWN") ? "unknown" : "low");
    try {
      out.put("channel", json.readTree(payload).path("channel").asText("SYSTEM"));
    } catch (Exception e) {
      out.put("channel", "UNKNOWN");
    }
    return out;
  }
}
