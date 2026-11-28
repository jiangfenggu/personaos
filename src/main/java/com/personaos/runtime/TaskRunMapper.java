package com.personaos.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * {@code task_run} 表访问入口。
 *
 * <p>业务层通过 {@link TaskRunStore} 创建和关闭 run，避免运行生命周期散落在 Worker 分支里。</p>
 *
 * @since 0.0.1
 */
@Mapper
public interface TaskRunMapper extends BaseMapper<TaskRun> {
}
