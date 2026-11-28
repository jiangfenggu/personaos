package com.personaos.approval.risk;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.agent.TaskRunContext;
import com.personaos.infra.ApiProblemException;
import com.personaos.runtime.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 风险复核是“允许继续生成草稿”的许可，不是发送许可。 所有写入按任务行→复核行的顺序加锁，防止审核与租约回收交叉死锁。 许可绑定原始任务载荷摘要和策略版本；重新投递不同内容不能借用旧批准。
 */
@Service
@RequiredArgsConstructor
public class RiskReviewService {
  public static final String POLICY_VERSION = "social-risk-v1";
  private final JdbcTemplate jdbc;
  private final TaskSnapshotStore snapshots;
  private final ObjectMapper json;

  /** 只由 Worker 的结果提交事务调用；没有当前租约就不能创建可审核对象。 */
  @Transactional(propagation = Propagation.MANDATORY)
  public void create(TaskMessage task, String leaseOwner, String reason) {
    snapshots.requireActiveClaim(task.getTaskId(), leaseOwner);
    if (!TaskTypes.SOCIAL_REPLY.equals(task.getTaskType()))
      throw ApiProblemException.invalid("只有社交任务可进入风险复核");
    try {
      var payload = json.readTree(task.getPayload());
      String content = payload.path("content").asText("");
      jdbc.update(
          "INSERT INTO risk_review(task_id,payload_hash,policy_version,channel,reason,summary)"
              + " VALUES (?,?,?,?,?,?) ON CONFLICT(task_id,payload_hash,policy_version) DO NOTHING",
          task.getTaskId(),
          fingerprint(task.getPayload()),
          POLICY_VERSION,
          payload.path("channel").asText("WECHAT"),
          reason,
          content.substring(0, Math.min(content.length(), 300)));
    } catch (java.io.IOException e) {
      throw ApiProblemException.invalid("任务载荷无法解析");
    }
  }

  /** 安全过滤始终先执行；本方法只回答当前任务是否已有完全匹配的风险许可。 */
  public boolean approved(TaskRunContext context) {
    if (context == null) return false;
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM risk_review WHERE task_id=? "
                + "AND payload_hash=? AND policy_version=? AND status='APPROVED')",
            Boolean.class,
            context.taskId(),
            fingerprint(context.payload()),
            POLICY_VERSION));
  }

  public List<Map<String, Object>> list(Long before, String status, int limit) {
    return jdbc.queryForList(
        "SELECT * FROM risk_review WHERE (?::bigint IS NULL OR id<?) "
            + "AND (?::text IS NULL OR status=?) ORDER BY id DESC LIMIT ?",
        before,
        before,
        status,
        status,
        Math.max(1, Math.min(limit, 100)));
  }

  public Map<String, Object> get(long id) {
    var rows = jdbc.queryForList("SELECT * FROM risk_review WHERE id=?", id);
    if (rows.isEmpty()) throw ApiProblemException.missing("风险复核不存在");
    return rows.get(0);
  }

  /** 同结论重试返回原记录；相反结论、旧版本和变更后的载荷拒绝覆盖。 */
  @Transactional
  public Map<String, Object> decide(long id, long version, String decision, String note) {
    if (!List.of("APPROVED", "REJECTED").contains(decision))
      throw ApiProblemException.invalid("审核结论无效");
    var initial = get(id);
    String taskId = (String) initial.get("task_id");
    TaskState task = snapshots.lockForBusiness(taskId);
    var row = jdbc.queryForMap("SELECT * FROM risk_review WHERE id=? FOR UPDATE", id);
    if (decision.equals(row.get("status"))) return row;
    if (!"PENDING".equals(row.get("status"))
        || ((Number) row.get("version")).longValue() != version)
      throw ApiProblemException.conflict("复核已处理或版本过期");
    if (task == null
        || task.getStatus() != TaskStatus.SUSPENDED
        || task.getCurrentStep() != TaskStep.RISK_REVIEW
        || !TaskTypes.SOCIAL_REPLY.equals(task.getTaskType())
        || !fingerprint(task.getPayload()).equals(row.get("payload_hash"))
        || !POLICY_VERSION.equals(row.get("policy_version")))
      throw ApiProblemException.conflict("任务或风险策略已改变");
    jdbc.update(
        "UPDATE risk_review SET status=?,version=version+1,note=?,decided_at=CURRENT_TIMESTAMP"
            + " WHERE id=?",
        decision,
        note,
        id);
    boolean changed =
        "APPROVED".equals(decision)
            ? snapshots.resumeForDispatch(taskId)
            : snapshots.transitionFrom(
                taskId,
                TaskStatus.SUSPENDED,
                TaskStatus.FAILED,
                TaskStep.FAILED,
                "risk review rejected");
    if (!changed) throw ApiProblemException.conflict("任务状态已改变");
    return get(id); // Dispatcher reads READY after commit; Redis is not required for correctness.
  }

  public static String fingerprint(String payload) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(payload.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
