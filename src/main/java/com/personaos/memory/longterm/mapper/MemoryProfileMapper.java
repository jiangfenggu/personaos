package com.personaos.memory.longterm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.personaos.memory.longterm.model.MemoryProfile;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 高层画像访问入口。
 *
 * <p>画像是原子事实的投影结果，不是事实源。Mapper 单独放置便于后续控制台、
 * 召回链路和离线梦境任务复用同一份画像读写接口。</p>
 */
@Mapper
public interface MemoryProfileMapper extends BaseMapper<MemoryProfile> {
    /** External enrichment is computed without a transaction and applied only to its exact facts version. */
    @Update("UPDATE memory_profile SET profile_json=jsonb_set(profile_json,'{externalPersonality}', " +
            "#{result,typeHandler=com.personaos.infra.JsonMapTypeHandler},true), version=version+1, updated_at=CURRENT_TIMESTAMP WHERE id=#{id} AND version=#{version}")
    int enrichIfCurrent(@Param("id") Long id, @Param("version") Integer version, @Param("result") java.util.Map<String,Object> result);
}
