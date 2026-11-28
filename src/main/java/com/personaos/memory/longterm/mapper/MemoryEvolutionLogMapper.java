package com.personaos.memory.longterm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.personaos.memory.longterm.model.MemoryEvolutionLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 记忆进化审计日志访问入口。
 */
@Mapper
public interface MemoryEvolutionLogMapper extends BaseMapper<MemoryEvolutionLog> {
}
