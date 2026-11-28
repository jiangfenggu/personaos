package com.personaos.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * {@code task_event} 表访问入口。
 *
 * <p>事件表只追加、不更新，调用方应该通过 {@link TaskEventStore} 写入，避免散落的业务代码
 * 直接拼接事件载荷。</p>
 *
 * @since 0.0.1
 */
@Mapper
public interface TaskEventMapper extends BaseMapper<TaskEvent> {
}
