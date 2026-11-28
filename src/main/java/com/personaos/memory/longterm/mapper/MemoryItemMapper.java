package com.personaos.memory.longterm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.personaos.memory.longterm.model.MemoryItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 长期记忆原子条目访问入口。
 *
 * <p>Mapper 放在 {@code memory.longterm.mapper} 下，是为了和旧的
 * {@code procedural_memory} 访问层区分开。后续如果增加向量召回、关键词召回、
 * 记忆状态治理，也应该先扩展长期记忆子包内的访问接口，不要污染程序记忆包。</p>
 */
@Mapper
public interface MemoryItemMapper extends BaseMapper<MemoryItem> {

    /**
     * Serialize all mutations for one subject, including its first profile insert.
     * Call inside a short transaction, before taking any memory row locks.
     */
    @Select("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(json_build_array(#{owner}, #{type}, #{subject})::text, 0))")
    int lockSubject(@Param("owner") String owner, @Param("type") String type, @Param("subject") String subject);

    /** Insert an observation with zero counted sources; evidence acceptance increments it once. */
    @Insert("INSERT INTO memory_item(owner_id, subject_type, subject_id, memory_type, scope_type, scope_id, content, summary, attributes_json, importance_score, confidence_score, source_count, status) " +
            "VALUES(#{ownerId}, #{subjectType}, #{subjectId}, #{memoryType}, #{scopeType}, #{scopeId}, #{content}, #{summary}, " +
            "#{attributesJson,typeHandler=com.personaos.infra.JsonMapTypeHandler}, #{importanceScore}, 0.72, 0, 'ACTIVE') ON CONFLICT DO NOTHING")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertFactIfAbsent(MemoryItem fact);

    /** Count only a newly accepted source; never lower owner-confirmed confidence. */
    @Update("UPDATE memory_item SET source_count=COALESCE(source_count,0)+1, " +
            "confidence_score=GREATEST(COALESCE(confidence_score,0.7), LEAST(0.98,COALESCE(confidence_score,0.7)+0.03)), updated_at=CURRENT_TIMESTAMP WHERE id=#{id} AND status='ACTIVE'")
    int acceptSource(@Param("id") Long id);

    /** Targeted lifecycle write preserves concurrent access statistics and confirmation metadata. */
    @Update("UPDATE memory_item SET status=#{status}, valid_to=#{validTo}, updated_at=CURRENT_TIMESTAMP WHERE id=#{id}")
    int changeStatus(@Param("id") Long id, @Param("status") String status, @Param("validTo") LocalDateTime validTo);

    /** Merge source and confirmation fields while preserving all unrelated columns. */
    @Update("UPDATE memory_item SET source_count=#{sources}, confidence_score=GREATEST(COALESCE(confidence_score,0),#{confidence}), " +
            "attributes_json=COALESCE(attributes_json,'{}'::jsonb) || #{attributes,typeHandler=com.personaos.infra.JsonMapTypeHandler}, updated_at=CURRENT_TIMESTAMP WHERE id=#{id}")
    int mergeMetadata(@Param("id") Long id, @Param("sources") int sources, @Param("confidence") double confidence,
                      @Param("attributes") java.util.Map<String,Object> attributes);

    /** Confirmation touches only confirmation fields, never stale counters or lifecycle data. */
    @Update("UPDATE memory_item SET confidence_score=GREATEST(COALESCE(confidence_score,0),#{confidence}), " +
            "attributes_json=COALESCE(attributes_json,'{}'::jsonb) || jsonb_build_object('ownerConfirmed',true,'confirmedByRuleId',CAST(#{ruleId} AS bigint)), " +
            "updated_at=CURRENT_TIMESTAMP WHERE id=#{id} AND status='ACTIVE'")
    int confirmFact(@Param("id") Long id,@Param("ruleId") Long ruleId,@Param("confidence") double confidence);

    /**
     * 批量记录一次召回命中：命中的记忆项 access_count 自增，并刷新 last_accessed_at。
     *
     * <p>召回是读路径的高频操作，因此这里用一条批量 UPDATE 完成，而不是逐条 selectById + updateById。
     * 该操作只影响访问统计，不改变记忆内容或状态，因此不写状态流转日志。</p>
     *
     * @param ids 本次召回命中的记忆 ID 列表，为空时不执行
     * @param accessedAt 命中时间
     * @return 受影响的行数
     */
    @Update("<script>WITH locked AS MATERIALIZED (SELECT id FROM memory_item WHERE status='ACTIVE' AND id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach> ORDER BY id FOR UPDATE) " +
            "UPDATE memory_item m SET access_count=COALESCE(m.access_count,0)+1, last_accessed_at=GREATEST(m.last_accessed_at,#{accessedAt}) " +
            "FROM locked WHERE m.id=locked.id</script>")
    int recordAccess(@Param("ids") List<Long> ids, @Param("accessedAt") LocalDateTime accessedAt);
}
