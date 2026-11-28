package com.personaos.orchestration;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 事件仅用于加速；定时扫描从数据库恢复丢失或早到的审批通知。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PlanApprovalRecoveryJob {
  private final JdbcTemplate jdbc;
  private final PlanV2Store store;

  @Scheduled(fixedDelayString = "${personaos.plans.recovery-ms:10000}")
  public void recover() {
    for (String id :
        jdbc.queryForList(
            "SELECT p.task_id FROM task_plan p JOIN task_snapshot t ON p.task_id=t.task_id WHERE"
                + " p.schema_version=2 AND t.status='SUSPENDED' ORDER BY p.updated_at LIMIT 100",
            String.class)) {
      try {
        store.reconcile(id);
      } catch (Exception e) {
        log.warn("[plan] approval recovery failed task={}", id, e);
      }
    }
  }
}
