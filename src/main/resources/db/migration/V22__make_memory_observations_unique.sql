-- Exact content is the identity; preserve case and whitespace rather than conflating distinct facts.
-- PostgreSQL 16 (the supported Compose database) provides NULLS NOT DISTINCT.
CREATE TEMP TABLE memory_upgrade_map ON COMMIT DROP AS
SELECT id AS source_id, first_value(id) OVER (
    PARTITION BY owner_id,subject_type,subject_id,memory_type,scope_type,scope_id,content
    ORDER BY (attributes_json->>'ownerConfirmed' = 'true') DESC NULLS LAST,
             confidence_score DESC NULLS LAST,source_count DESC NULLS LAST,id
) AS kept_id FROM memory_item WHERE status='ACTIVE';

-- Keep full original rows and source references before changing any historic attachment.
INSERT INTO memory_evolution_log(action,memory_id,detail_json)
SELECT 'MIGRATE_EXACT',m.kept_id,jsonb_build_object(
    'originalItems',jsonb_agg(to_jsonb(i)),
    'originalEvidence',COALESCE((SELECT jsonb_agg(to_jsonb(e)) FROM memory_evidence e
      JOIN memory_upgrade_map em ON em.source_id=e.memory_id WHERE em.kept_id=m.kept_id),'[]'::jsonb))
FROM memory_upgrade_map m JOIN memory_item i ON i.id=m.source_id
GROUP BY m.kept_id HAVING count(*)>1;

WITH counts AS (
 SELECT m.kept_id,
   SUM(GREATEST(COALESCE(i.source_count,0)-(SELECT count(*) FROM memory_evidence e WHERE e.memory_id=i.id),0))
   +(SELECT count(DISTINCT (e.evidence_type,e.evidence_id)) FROM memory_evidence e
     JOIN memory_upgrade_map em ON em.source_id=e.memory_id WHERE em.kept_id=m.kept_id) AS sources,
   MAX(COALESCE(i.confidence_score,0)) AS confidence,
   bool_or(COALESCE(i.attributes_json->>'ownerConfirmed'='true',false)) AS confirmed
 FROM memory_upgrade_map m JOIN memory_item i ON i.id=m.source_id GROUP BY m.kept_id
)
UPDATE memory_item i SET source_count=GREATEST(1,c.sources)::integer,
 confidence_score=GREATEST(COALESCE(i.confidence_score,0),c.confidence,CASE WHEN c.confirmed THEN 1.0 ELSE 0.0 END),updated_at=CURRENT_TIMESTAMP
FROM counts c WHERE i.id=c.kept_id;
UPDATE memory_item i SET status='SUPERSEDED',valid_to=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP
FROM memory_upgrade_map m WHERE i.id=m.source_id AND m.source_id<>m.kept_id;
UPDATE memory_evidence e SET memory_id=m.kept_id FROM memory_upgrade_map m
WHERE e.memory_id=m.source_id AND m.source_id<>m.kept_id;

-- Duplicate evidence excerpts remain auditable, even for facts that did not need merging.
INSERT INTO memory_evolution_log(action,memory_id,detail_json)
SELECT 'MIGRATE_EVIDENCE',memory_id,jsonb_build_object('originalEvidence',jsonb_agg(to_jsonb(e)))
FROM memory_evidence e GROUP BY memory_id
HAVING count(*)>count(DISTINCT (evidence_type,evidence_id));
WITH ranked AS (SELECT id,row_number() OVER(PARTITION BY memory_id,evidence_type,evidence_id ORDER BY id) AS n FROM memory_evidence)
DELETE FROM memory_evidence WHERE id IN (SELECT id FROM ranked WHERE n>1);

UPDATE memory_profile p SET source_memory_ids=(
 SELECT string_agg(DISTINCT COALESCE(m.kept_id::text,trim(s.value)),',' ORDER BY COALESCE(m.kept_id::text,trim(s.value)))
 FROM regexp_split_to_table(COALESCE(p.source_memory_ids,''),',') AS s(value)
 LEFT JOIN memory_upgrade_map m ON m.source_id::text=trim(s.value) WHERE trim(s.value)<>''
),version=COALESCE(version,0)+1;

CREATE UNIQUE INDEX uk_memory_active_fact ON memory_item
 (owner_id,subject_type,subject_id,memory_type,scope_type,scope_id,md5(content)) NULLS NOT DISTINCT WHERE status='ACTIVE';
CREATE UNIQUE INDEX uk_memory_evidence_source ON memory_evidence(memory_id,evidence_type,evidence_id);
COMMENT ON INDEX uk_memory_active_fact IS '同主体类型作用域的活跃原文唯一；应用复核完整原文，摘要冲突必须报错而非复用其他事实';
