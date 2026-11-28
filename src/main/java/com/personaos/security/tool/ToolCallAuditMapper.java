package com.personaos.security.tool;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * tool_call_audit 表访问入口。
 */
@Mapper
public interface ToolCallAuditMapper extends BaseMapper<ToolCallAudit> {
}
