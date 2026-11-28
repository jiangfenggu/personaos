package com.personaos.memory.longterm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.personaos.memory.longterm.model.MemoryRecallLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 记忆召回审计日志表的 MyBatis-Plus Mapper。
 *
 * <p>记录每次长期记忆回读的上下文摘要与命中记忆 ID，便于治理与做梦机制分析。</p>
 */
@Mapper
public interface MemoryRecallLogMapper extends BaseMapper<MemoryRecallLog> {
}
