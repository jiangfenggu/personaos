package com.personaos.memory;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 每个计划独立事务：单条经验损坏不会阻断其他计划补记。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ExecutionLearningJob {
  private final JdbcTemplate jdbc;
  private final ExecutionLearningService learning;

  @Scheduled(fixedDelayString = "${personaos.plans.learning-ms:10000}")
  public void recover() {
    for (Long id :
        jdbc.queryForList(
            "SELECT plan_id FROM plan_experience_outbox WHERE processed=false ORDER BY plan_id"
                + " LIMIT 50",
            Long.class))
      try {
        learning.collect(id);
      } catch (Exception e) {
        log.warn("[learning] deferred plan={}", id, e);
      }
  }
}
