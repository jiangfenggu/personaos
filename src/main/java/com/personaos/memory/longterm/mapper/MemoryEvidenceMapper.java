package com.personaos.memory.longterm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.personaos.memory.longterm.model.MemoryEvidence;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 记忆证据访问入口。
 *
 * <p>证据访问层只负责长期记忆与原始证据之间的映射，不直接读取聊天正文或任务事件。
 * 这样可以保持“记忆层知道证据 ID，证据所属业务模块负责解释原文”的依赖方向。</p>
 */
@Mapper
public interface MemoryEvidenceMapper extends BaseMapper<MemoryEvidence> {

    /** A repeated source for the same fact is not a new observation. */
    @Insert("INSERT INTO memory_evidence(memory_id,evidence_type,evidence_id,evidence_excerpt) VALUES(#{memoryId},#{evidenceType},#{evidenceId},#{evidenceExcerpt}) ON CONFLICT DO NOTHING")
    int insertIfAbsent(MemoryEvidence evidence);

    /** Preserve distinct source keys while folding overlapping evidence onto the keeper. */
    @Insert("<script>INSERT INTO memory_evidence(memory_id,evidence_type,evidence_id,evidence_excerpt,created_at) " +
            "SELECT #{toId},evidence_type,evidence_id,evidence_excerpt,created_at FROM memory_evidence WHERE memory_id IN " +
            "<foreach collection='fromIds' item='id' open='(' separator=',' close=')'>#{id}</foreach> ORDER BY id ON CONFLICT DO NOTHING</script>")
    int copyDistinctEvidence(@Param("fromIds") List<Long> fromIds, @Param("toId") Long toId);

    /** Count distinct attached sources; the caller holds all relevant memory locks. */
    @Select("SELECT count(*) FROM memory_evidence WHERE memory_id=#{id}")
    int countSources(@Param("id") Long id);

    /**
     * 把一批被合并（SUPERSEDED）记忆的证据改挂到保留条上。
     *
     * <p>合并只把重复记忆标记为 SUPERSEDED，但证据仍指向旧记忆 ID。召回和证据审计按保留条查询时
     * 会丢失这部分证据链，因此合并后必须把证据 memory_id 重定向到保留条，保证保留条证据完整、可追溯。</p>
     *
     * @param fromIds 被合并记忆的 ID 列表，为空时不执行
     * @param toId 保留条记忆 ID
     * @return 受影响的行数
     */
    @Update("<script>" +
            "UPDATE memory_evidence SET memory_id = #{toId} " +
            "WHERE memory_id IN <foreach collection='fromIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</script>")
    int repointEvidence(@Param("fromIds") List<Long> fromIds, @Param("toId") Long toId);
}
