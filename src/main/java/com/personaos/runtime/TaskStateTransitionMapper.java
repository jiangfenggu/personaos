package com.personaos.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * task_state_transition 表访问入口。
 */
@Mapper
public interface TaskStateTransitionMapper extends BaseMapper<TaskStateTransition> {
}
