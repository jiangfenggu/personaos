package com.personaos.memory.graph;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.approval.risk.RiskReviewService;
import com.personaos.infra.ApiProblemException;
import com.personaos.owner.OwnerIdentityService;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 图谱是带来源的可重建投影。确认事实形成确定性边；模型提议只能生成待审核边。 外键同时约束 owner 与节点 ID，即使应用错误传入其他主人的节点也不能跨域建立关系。 */
@Service
@RequiredArgsConstructor
public class KnowledgeGraphService {
  private final JdbcTemplate jdbc;
  private final OwnerIdentityService owners;
  private final ObjectMapper json;

  @Transactional
  public Map<String, Object> refresh() {
    String owner = owners.ownerKey();
    jdbc.queryForObject(
        "SELECT pg_advisory_xact_lock(hashtextextended(?,0))", Object.class, "graph:" + owner);
    jdbc.update(
        "UPDATE knowledge_relation SET status='INACTIVE' WHERE owner_id=? AND (origin_key LIKE"
            + " 'fact:%' OR origin_key LIKE 'identity:%')",
        owner);
    int count = 0;
    for (var fact :
        jdbc.queryForList(
            "SELECT * FROM memory_item WHERE owner_id=? AND status='ACTIVE' AND"
                + " attributes_json->>'ownerConfirmed'='true' ORDER BY id",
            owner)) {
      String type = String.valueOf(fact.get("subject_type")),
          subject = String.valueOf(fact.get("subject_id"));
      long source =
          node(owner, "subject:" + type + ":" + subject, "SUBJECT", subject, type, subject);
      long target =
          node(
              owner,
              "fact:" + fact.get("id"),
              "FACT",
              String.valueOf(fact.get("content")),
              type,
              subject);
      relation(
          owner,
          source,
          target,
          "HAS_FACT",
          "CONFIRMED",
          "fact:" + fact.get("id"),
          Map.of("memoryId", fact.get("id")));
      count++;
    }
    for (var identity :
        jdbc.queryForList(
            "SELECT * FROM external_identity WHERE owner_id=? AND status='ACTIVE' ORDER BY id",
            owner)) {
      String type = String.valueOf(identity.get("subject_type")),
          subject = String.valueOf(identity.get("subject_id"));
      long source =
          node(owner, "subject:" + type + ":" + subject, "SUBJECT", subject, type, subject);
      long target =
          node(
              owner,
              "identity:" + identity.get("id"),
              "EXTERNAL_IDENTITY",
              identity.get("channel") + ":" + identity.get("external_id"),
              type,
              subject);
      relation(
          owner,
          source,
          target,
          "HAS_IDENTITY",
          "CONFIRMED",
          "identity:" + identity.get("id"),
          Map.of("identityId", identity.get("id")));
      count++;
    }
    return Map.of("relationsProjected", count);
  }

  private long node(
      String owner, String key, String kind, String label, String type, String subject) {
    return jdbc.queryForObject(
        "INSERT INTO knowledge_node(owner_id,node_key,kind,label,subject_type,subject_id) VALUES"
            + " (?,?,?,?,?,?) ON CONFLICT(owner_id,node_key) DO UPDATE SET label=EXCLUDED.label"
            + " RETURNING id",
        Long.class,
        owner,
        key,
        kind,
        label,
        type,
        subject);
  }

  private void relation(
      String owner,
      long source,
      long target,
      String predicate,
      String status,
      String key,
      Map<String, Object> evidence) {
    jdbc.update(
        "INSERT INTO"
            + " knowledge_relation(owner_id,source_id,target_id,predicate,status,origin_key,evidence)"
            + " VALUES (?,?,?,?,?,?,?::jsonb) ON CONFLICT(owner_id,origin_key) DO UPDATE SET"
            + " status=EXCLUDED.status,evidence=EXCLUDED.evidence",
        owner,
        source,
        target,
        predicate,
        status,
        key,
        encode(evidence));
  }

  public Map<String, Object> graph(String subjectType, String subjectId, int limit) {
    String owner = owners.ownerKey();
    int cap = Math.max(1, Math.min(limit, 200));
    var relations =
        jdbc.queryForList(
            "SELECT r.*,r.evidence::text AS evidence_json FROM knowledge_relation r JOIN"
                + " knowledge_node n ON n.id=r.source_id WHERE r.owner_id=? AND"
                + " r.status<>'INACTIVE' AND (?::text IS NULL OR (n.subject_type=? AND"
                + " n.subject_id=?)) ORDER BY r.id DESC LIMIT ?",
            owner,
            subjectType,
            subjectType,
            subjectId,
            cap);
    Set<Long> ids = new HashSet<>();
    for (var row : relations) {
      ids.add(((Number) row.get("source_id")).longValue());
      ids.add(((Number) row.get("target_id")).longValue());
      row.remove("evidence");
    }
    var nodes = new ArrayList<Map<String, Object>>();
    for (Long id : ids)
      nodes.add(
          jdbc.queryForMap("SELECT * FROM knowledge_node WHERE owner_id=? AND id=?", owner, id));
    return Map.of("nodes", nodes, "relations", relations);
  }

  /** 模型关系提议必须有同一主体下的确认事实作证据；禁止用任意正文直接确立事实。 */
  @Transactional
  public void propose(long source, long target, String predicate, List<Long> evidenceIds) {
    String owner = owners.ownerKey();
    if (predicate == null
        || !predicate.matches("[A-Z][A-Z0-9_]{0,63}")
        || evidenceIds == null
        || evidenceIds.isEmpty()
        || evidenceIds.size() > 20) throw ApiProblemException.invalid("关系和证据无效");
    var nodes =
        jdbc.queryForList(
            "SELECT * FROM knowledge_node WHERE owner_id=? AND id IN (?,?) ORDER BY id FOR UPDATE",
            owner,
            source,
            target);
    if (nodes.size() != 2) throw ApiProblemException.invalid("关系节点必须属于当前主人且不能相同");
    var a = nodes.get(0);
    var b = nodes.get(1);
    if (!Objects.equals(a.get("subject_type"), b.get("subject_type"))
        || !Objects.equals(a.get("subject_id"), b.get("subject_id")))
      throw ApiProblemException.invalid("首版候选关系不能跨主体");
    for (Long id : evidenceIds)
      if (!Boolean.TRUE.equals(
          jdbc.queryForObject(
              "SELECT EXISTS(SELECT 1 FROM memory_item WHERE id=? AND owner_id=? AND subject_type=?"
                  + " AND subject_id=? AND status='ACTIVE' AND"
                  + " attributes_json->>'ownerConfirmed'='true')",
              Boolean.class,
              id,
              owner,
              a.get("subject_type"),
              a.get("subject_id")))) throw ApiProblemException.invalid("证据不可用");
    String key =
        "inference:"
            + RiskReviewService.fingerprint(
                source + ":" + predicate + ":" + target + ":" + new TreeSet<>(evidenceIds));
    jdbc.update(
        "INSERT INTO"
            + " knowledge_relation(owner_id,source_id,target_id,predicate,status,origin_key,evidence)"
            + " VALUES (?,?,?,?,'PENDING',?,?::jsonb) ON CONFLICT DO NOTHING",
        owner,
        source,
        target,
        predicate,
        key,
        encode(Map.of("memoryIds", evidenceIds)));
  }

  @Transactional
  public void decide(long id, long version, String decision) {
    if (!Set.of("CONFIRMED", "REJECTED").contains(decision))
      throw ApiProblemException.invalid("关系审核结论无效");
    var rows =
        jdbc.queryForList(
            "SELECT evidence::text AS evidence FROM knowledge_relation WHERE id=? AND owner_id=?"
                + " AND version=? AND status='PENDING' FOR UPDATE",
            id,
            owners.ownerKey(),
            version);
    if (rows.isEmpty()) throw ApiProblemException.conflict("关系已处理或版本改变");
    if ("CONFIRMED".equals(decision))
      try {
        var evidence = json.readTree(String.valueOf(rows.get(0).get("evidence"))).path("memoryIds");
        if (!evidence.isArray() || evidence.isEmpty())
          throw ApiProblemException.conflict("关系缺少可核对事实来源");
        for (var memoryId : evidence)
          if (!Boolean.TRUE.equals(
              jdbc.queryForObject(
                  "SELECT EXISTS(SELECT 1 FROM memory_item WHERE id=? AND owner_id=? AND"
                      + " status='ACTIVE' AND attributes_json->>'ownerConfirmed'='true')",
                  Boolean.class,
                  memoryId.asLong(),
                  owners.ownerKey()))) throw ApiProblemException.conflict("来源事实已失效，请重新生成候选");
      } catch (java.io.IOException e) {
        throw ApiProblemException.conflict("关系来源无法解析");
      }
    if (jdbc.update(
            "UPDATE knowledge_relation SET status=?,version=version+1 WHERE id=? AND owner_id=? AND"
                + " version=? AND status='PENDING'",
            decision,
            id,
            owners.ownerKey(),
            version)
        != 1) throw ApiProblemException.conflict("关系已处理或版本改变");
  }

  private String encode(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (Exception e) {
      throw new IllegalArgumentException(e);
    }
  }
}
