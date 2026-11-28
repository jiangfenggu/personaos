package com.personaos.memory.longterm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.personaos.memory.longterm.model.ExternalIdentity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 外部身份映射表的 MyBatis-Plus Mapper。
 *
 * <p>负责渠道侧 externalId 与系统内 subject 之间的持久化读写。</p>
 */
@Mapper
public interface ExternalIdentityMapper extends BaseMapper<ExternalIdentity> {
}
