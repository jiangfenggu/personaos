package com.personaos.orchestration;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * task_plan 表访问入口。状态写入统一走 {@link PlanStore}。
 */
@Mapper
public interface TaskPlanMapper extends BaseMapper<TaskPlan> {
    /** 并发创建冲突不触发 PostgreSQL 事务失败；输家可在当前事务读取赢家。 */
    @org.apache.ibatis.annotations.Insert("INSERT INTO task_plan(task_id,plan_source,status,created_at,updated_at) "
            + "VALUES(#{taskId},#{planSource},#{status},#{createdAt},#{updatedAt}) ON CONFLICT(task_id) DO NOTHING")
    @org.apache.ibatis.annotations.Options(useGeneratedKeys = true, keyProperty = "id")
    int insertIfAbsent(TaskPlan plan);
}
