package com.personaos.rag;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.sql.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;

/** 独立可选库测试：历史无归属知识保持管理私有，SQL 的 scope 条件不能被向量排序绕过。 */
@Testcontainers(disabledWithoutDocker = true)
@org.springframework.test.annotation.DirtiesContext(
    classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
    properties = {
      "spring.task.scheduling.enabled=false",
      "personaos.runtime.worker.enabled=false",
      "personaos.runtime.dispatcher.enabled=false",
      "personaos.rag.enabled=false"
    })
class RagVisibilityPostgresIntegrationTest {
  @Autowired RagDocumentMapper mapper;

  @Container
  static PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>(
          DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Test
  void optionalUpgradeKeepsLegacyPrivateAndFiltersBeforeRanking() throws Exception {
    try (Connection db =
            DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Statement sql = db.createStatement()) {
      sql.execute(Files.readString(Path.of("src/main/resources/db/optional/rag_pgvector.sql")));
      sql.execute("INSERT INTO rag_document(content) VALUES ('legacy secret')");
      sql.execute(
          Files.readString(Path.of("src/main/resources/db/optional/rag_visibility_v2.sql")));
      sql.execute(
          Files.readString(
              Path.of(
                  "src/main/resources/db/optional/rag_visibility_v2.sql"))); // repeatable optional
      // upgrade
      sql.execute(
          "INSERT INTO rag_document(content,owner_id,visibility,subject_type,subject_id) VALUES"
              + " ('private"
              + " owner','owner','OWNER_PRIVATE',NULL,NULL),('shared','owner','OWNER_SHARED',NULL,NULL),"
              + "('alice','owner','SUBJECT_PRIVATE','CONTACT','alice'),('bob','owner','SUBJECT_PRIVATE','CONTACT','bob'),('other"
              + " owner','other','OWNER_SHARED',NULL,NULL)");
      try (ResultSet rows =
          sql.executeQuery(
              "SELECT content FROM rag_document WHERE owner_id='owner' AND"
                  + " (visibility='OWNER_SHARED' OR (visibility='SUBJECT_PRIVATE' AND"
                  + " subject_type='CONTACT' AND subject_id='alice')) ORDER BY id")) {
        assertTrue(rows.next());
        assertEquals("shared", rows.getString(1));
        assertTrue(rows.next());
        assertEquals("alice", rows.getString(1));
        assertFalse(rows.next());
      }
      try (ResultSet legacy =
          sql.executeQuery(
              "SELECT owner_id,visibility FROM rag_document WHERE content='legacy secret'")) {
        assertTrue(legacy.next());
        assertNull(legacy.getString(1));
        assertEquals("OWNER_PRIVATE", legacy.getString(2));
      }
      float[] embedding = new float[768];
      embedding[0] = 1;
      String literal = RagService.toVectorLiteral(embedding);
      try (var update = db.prepareStatement("UPDATE rag_document SET embedding=?::vector")) {
        update.setString(1, literal);
        update.executeUpdate();
      }
      var visible = mapper.searchVisible(literal, "owner", "CONTACT", "alice", 20);
      assertEquals(
          java.util.Set.of("shared", "alice"),
          visible.stream()
              .map(RagSearchResult::getContent)
              .collect(java.util.stream.Collectors.toSet()));
      assertEquals(
          java.util.Set.of("shared"),
          mapper.searchVisible(literal, "owner", "GROUP", "alice", 20).stream()
              .map(RagSearchResult::getContent)
              .collect(java.util.stream.Collectors.toSet()));
      assertTrue(mapper.searchVisible(literal, "no-owner", "CONTACT", "alice", 20).isEmpty());
    }
  }
}
