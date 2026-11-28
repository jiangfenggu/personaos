package com.personaos.memory.longterm.service;

import static org.junit.jupiter.api.Assertions.*;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.memory.longterm.mapper.*;
import com.personaos.memory.longterm.model.*;
import com.personaos.model.IncomingMessage;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Actual PostgreSQL locks, upgrade data and transaction rollbacks; never substitutes mocks for SQL.
 */
@org.springframework.test.annotation.DirtiesContext(
    classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    properties = {
      "spring.task.scheduling.enabled=false",
      "personaos.runtime.worker.enabled=false",
      "personaos.runtime.dispatcher.enabled=false",
      "personaos.mcp.enabled=false",
      "personaos.rag.enabled=false"
    })
class MemoryPostgresIntegrationTest {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:16-alpine")
          .withDatabaseName("memory_test")
          .withUsername("personaos")
          .withPassword("personaos");

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private MemoryFactStore facts;
  @Autowired private MemoryEvolutionStore evolution;
  @Autowired private MemoryItemMapper items;
  @Autowired private MemoryProfileMapper profiles;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;

  @Test
  void concurrentDeliveriesCountSourcesOnceAndPreserveConfirmation() throws Exception {
    var subject = subject();
    var message = message();
    var pool = Executors.newFixedThreadPool(2);
    var start = new CountDownLatch(1);
    try {
      Callable<Boolean> remember =
          () -> {
            start.await();
            return facts.remember(subject, message, 101L, List.of("fact"), "fact");
          };
      var a = pool.submit(remember);
      var b = pool.submit(remember);
      start.countDown();
      assertNotEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
      var item = rows(subject).get(0);
      assertEquals(1, item.getSourceCount());
      facts.remember(subject, message, 102L, List.of("fact"), "fact");
      assertEquals(2, items.selectById(item.getId()).getSourceCount());
      items.confirmFact(item.getId(), 1L, 1.0);
      facts.remember(subject, message, 103L, List.of("fact"), "fact");
      var confirmed = items.selectById(item.getId());
      assertEquals(3, confirmed.getSourceCount());
      assertEquals(1.0, confirmed.getConfidenceScore());
      assertEquals(Boolean.TRUE, confirmed.getAttributesJson().get("ownerConfirmed"));
      assertEquals(
          1,
          jdbc.queryForObject(
              "SELECT count(*) FROM memory_profile WHERE owner_id=?",
              Integer.class,
              subject.ownerId()));
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void ownerAndScopeRemainPartOfFactIdentity() {
    var subject = subject();
    var privateMessage = message();
    var group = message();
    group.setGroup(true);
    group.setGroupId("group");
    facts.remember(subject, privateMessage, 1L, List.of("fact"), "fact");
    facts.remember(subject, group, 1L, List.of("fact"), "fact");
    facts.remember(
        new MemorySubject(subject.ownerId() + "-other", "CONTACT", "friend"),
        privateMessage,
        1L,
        List.of("fact"),
        "fact");
    assertEquals(2, rows(subject).size());
  }

  @Test
  void failedMergeAuditRollsBackStatusEvidenceAndProfile() {
    var subject = subject();
    facts.remember(subject, message(), 1L, List.of("fact A"), "A");
    facts.remember(subject, message(), 2L, List.of("fact B"), "B");
    var rows = rows(subject);
    Long keeper = rows.get(0).getId(), source = rows.get(1).getId();
    jdbc.execute(
        "CREATE FUNCTION reject_memory_audit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF"
            + " NEW.action='MERGE_SIMILAR' AND NEW.memory_id="
            + keeper
            + " THEN RAISE EXCEPTION 'test audit outage'; END IF; RETURN NEW; END $$");
    jdbc.execute(
        "CREATE TRIGGER reject_memory_audit BEFORE INSERT ON memory_evolution_log FOR EACH ROW"
            + " EXECUTE FUNCTION reject_memory_audit()");
    try {
      assertThrows(
          org.springframework.dao.DataAccessException.class,
          () -> evolution.merge(rows, "MERGE_SIMILAR", 0.9, "text"));
      assertEquals("ACTIVE", items.selectById(source).getStatus());
      assertEquals(
          1,
          jdbc.queryForObject(
              "SELECT count(*) FROM memory_evidence WHERE memory_id=?", Integer.class, keeper));
      assertEquals(2, ((List<?>) profile(subject).getProfileJson().get("facts")).size());
    } finally {
      jdbc.execute("DROP TRIGGER reject_memory_audit ON memory_evolution_log");
      jdbc.execute("DROP FUNCTION reject_memory_audit()");
    }
    assertEquals(1, evolution.merge(rows, "MERGE_SIMILAR", 0.9, "text"));
    assertEquals("SUPERSEDED", items.selectById(source).getStatus());
    assertEquals(2, items.selectById(keeper).getSourceCount());
    assertEquals(
        2,
        jdbc.queryForObject(
            "SELECT count(*) FROM memory_evidence WHERE memory_id=?", Integer.class, keeper));
    assertEquals(1, ((List<?>) profile(subject).getProfileJson().get("facts")).size());
  }

  @Test
  void failedProjectionLeavesNoFactAndStaleEnrichmentIsRejected() {
    var subject = subject();
    jdbc.execute(
        "CREATE FUNCTION reject_memory_profile() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF"
            + " NEW.owner_id='"
            + subject.ownerId()
            + "' THEN RAISE EXCEPTION 'test projection outage'; END IF; RETURN NEW; END $$");
    jdbc.execute(
        "CREATE TRIGGER reject_memory_profile BEFORE INSERT ON memory_profile FOR EACH ROW EXECUTE"
            + " FUNCTION reject_memory_profile()");
    try {
      assertThrows(
          org.springframework.dao.DataAccessException.class,
          () -> facts.remember(subject, message(), 1L, List.of("fact"), "fact"));
      assertTrue(rows(subject).isEmpty());
      assertEquals(
          0,
          jdbc.queryForObject(
              "SELECT count(*) FROM memory_evidence e JOIN memory_item i ON i.id=e.memory_id WHERE"
                  + " i.owner_id=?",
              Integer.class,
              subject.ownerId()));
    } finally {
      jdbc.execute("DROP TRIGGER reject_memory_profile ON memory_profile");
      jdbc.execute("DROP FUNCTION reject_memory_profile()");
    }
    facts.remember(subject, message(), 1L, List.of("fact"), "fact");
    var old = profile(subject);
    facts.remember(subject, message(), 2L, List.of("new fact"), "new fact");
    assertEquals(
        0, profiles.enrichIfCurrent(old.getId(), old.getVersion(), Map.of("summary", "stale")));
    assertFalse(profile(subject).getProfileJson().containsKey("externalPersonality"));
  }

  @Test
  void upgradePreservesConfirmedFactOriginalEvidenceAndReferences() {
    String schema = "memory_upgrade_" + UUID.randomUUID().toString().replace("-", "");
    org.flywaydb.core.Flyway.configure()
        .dataSource(dataSource)
        .schemas(schema)
        .defaultSchema(schema)
        .target("21")
        .load()
        .migrate();
    Long first =
        jdbc.queryForObject(
            "INSERT INTO "
                + schema
                + ".memory_item(owner_id,subject_type,subject_id,memory_type,content,source_count)"
                + " VALUES ('owner','CONTACT','friend','FACT','same',1) RETURNING id",
            Long.class);
    Long confirmed =
        jdbc.queryForObject(
            "INSERT INTO "
                + schema
                + ".memory_item(owner_id,subject_type,subject_id,memory_type,content,source_count,attributes_json)"
                + " VALUES"
                + " ('owner','CONTACT','friend','FACT','same',2,'{\"ownerConfirmed\":true}'::jsonb)"
                + " RETURNING id",
            Long.class);
    jdbc.update(
        "INSERT INTO "
            + schema
            + ".memory_evidence(memory_id,evidence_type,evidence_id,evidence_excerpt) VALUES"
            + " (?,'CHAT_MESSAGE','one','original'),(?,'CHAT_MESSAGE','one','replay'),(?,'CHAT_MESSAGE','two','other')",
        first,
        confirmed,
        confirmed);
    jdbc.update(
        "INSERT INTO "
            + schema
            + ".memory_profile(owner_id,subject_type,subject_id,source_memory_ids) VALUES"
            + " ('owner','CONTACT','friend',?)",
        first + "," + confirmed);
    org.flywaydb.core.Flyway.configure()
        .dataSource(dataSource)
        .schemas(schema)
        .defaultSchema(schema)
        .load()
        .migrate();
    assertEquals(
        "SUPERSEDED",
        jdbc.queryForObject(
            "SELECT status FROM " + schema + ".memory_item WHERE id=?", String.class, first));
    assertEquals(
        2,
        jdbc.queryForObject(
            "SELECT source_count FROM " + schema + ".memory_item WHERE id=?",
            Integer.class,
            confirmed));
    assertEquals(
        1.0,
        jdbc.queryForObject(
            "SELECT confidence_score FROM " + schema + ".memory_item WHERE id=?",
            Double.class,
            confirmed));
    assertEquals(
        2,
        jdbc.queryForObject(
            "SELECT count(*) FROM " + schema + ".memory_evidence WHERE memory_id=?",
            Integer.class,
            confirmed));
    assertEquals(
        confirmed.toString(),
        jdbc.queryForObject(
            "SELECT source_memory_ids FROM " + schema + ".memory_profile", String.class));
    assertEquals(
        2, jdbc.queryForObject("SELECT count(*) FROM " + schema + ".memory_item", Integer.class));
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT count(*) FROM " + schema + ".memory_evolution_log WHERE action='MIGRATE_EXACT'",
            Integer.class));
    assertEquals(
        2,
        jdbc.queryForObject(
            "SELECT jsonb_array_length(detail_json->'originalItems') FROM "
                + schema
                + ".memory_evolution_log WHERE action='MIGRATE_EXACT'",
            Integer.class));
  }

  private MemorySubject subject() {
    return new MemorySubject("test-" + UUID.randomUUID(), "CONTACT", "friend");
  }

  private IncomingMessage message() {
    return IncomingMessage.builder()
        .channel("WECHAT")
        .fromId("friend")
        .fromName("Friend")
        .content("fact")
        .build();
  }

  private List<MemoryItem> rows(MemorySubject subject) {
    return items.selectList(
        new LambdaQueryWrapper<MemoryItem>()
            .eq(MemoryItem::getOwnerId, subject.ownerId())
            .orderByAsc(MemoryItem::getId));
  }

  private MemoryProfile profile(MemorySubject subject) {
    return profiles.selectOne(
        new LambdaQueryWrapper<MemoryProfile>().eq(MemoryProfile::getOwnerId, subject.ownerId()));
  }
}
