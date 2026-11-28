package com.personaos.approval;

import com.personaos.approval.service.DraftService;
import com.personaos.infra.ApiProblemException;
import com.personaos.security.AdminHttpGuard;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

/** 草稿治理复用现有发送服务，HTTP 页面不能建立第二条外发路径。 */
@RestController
@RequestMapping("/api/drafts")
@RequiredArgsConstructor
public class DraftController {
  private final AdminHttpGuard guard;
  private final DraftService service;
  private final JdbcTemplate jdbc;

  @GetMapping
  public List<Map<String, Object>> list(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String before,
      @RequestParam(defaultValue = "50") int limit) {
    guard.require(token);
    return jdbc.queryForList(
        "SELECT d.*,n.status AS notification_status,n.attempt AS notification_attempt,n.error AS"
            + " notification_error FROM draft_message d LEFT JOIN draft_notification n"
            + " USING(draft_id) WHERE (?::text IS NULL OR d.status=?) AND (?::text IS NULL OR"
            + " d.draft_id<?) ORDER BY d.draft_id DESC LIMIT ?",
        status,
        status,
        before,
        before,
        Math.max(1, Math.min(100, limit)));
  }

  @GetMapping("/{id}")
  public Map<String, Object> get(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable String id) {
    guard.require(token);
    return find(id);
  }

  @PostMapping("/{id}/decisions")
  public Map<String, Object> decide(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable String id,
      @Valid @RequestBody Decision input) {
    guard.require(token);
    find(id);
    if (input.decision().startsWith("CONFIRMED_")) throw ApiProblemException.invalid("请使用发送结果核对入口");
    service.handleAdminDecision(id, input.version(), input.decision(), input.content(), null);
    return find(id);
  }

  @PostMapping("/{id}/reconciliation")
  public Map<String, Object> reconcile(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable String id,
      @Valid @RequestBody Reconciliation input) {
    guard.require(token);
    find(id);
    if (!List.of("CONFIRMED_SENT", "CONFIRMED_NOT_SENT").contains(input.resolution()))
      throw ApiProblemException.invalid("核对结论无效");
    service.handleAdminDecision(id, input.version(), input.resolution(), null, input.attempt());
    return find(id);
  }

  @PostMapping("/{id}/notification-reconciliation")
  public Map<String, Object> reconcileNotification(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable String id,
      @Valid @RequestBody Reconciliation input) {
    guard.require(token);
    find(id);
    String target =
        switch (input.resolution()) {
          case "CONFIRMED_SENT" -> "SENT";
          case "CONFIRMED_NOT_SENT" -> "PENDING";
          default -> throw ApiProblemException.invalid("核对结论无效");
        };
    if (jdbc.update(
            "UPDATE draft_notification SET status=?,updated_at=CURRENT_TIMESTAMP,error=NULL "
                + "WHERE draft_id=? AND attempt=? AND status IN ('UNKNOWN','FAILED')",
            target,
            id,
            input.attempt())
        != 1) throw ApiProblemException.conflict("通知尝试已改变");
    return Map.of("status", target);
  }

  private Map<String, Object> find(String id) {
    var rows = jdbc.queryForList("SELECT * FROM draft_message WHERE draft_id=?", id);
    if (rows.isEmpty()) throw ApiProblemException.missing("草稿不存在");
    return rows.get(0);
  }

  public record Decision(
      @Min(1) long version, @NotBlank String decision, @Size(max = 8000) String content) {}

  public record Reconciliation(
      @Min(1) long version, @NotBlank String attempt, @NotBlank String resolution) {}
}
