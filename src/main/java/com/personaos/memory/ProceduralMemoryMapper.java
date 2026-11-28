package com.personaos.memory;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 程序性记忆（成功/失败执行路径）表的 Mapper。
 *
 * <p>在 BaseMapper 之上提供按任务类型与执行路径的查询，以及成功率聚合统计，
 * 供任务规划与每日复盘使用。</p>
 */
@Mapper
public interface ProceduralMemoryMapper extends BaseMapper<ProceduralMemory> {

    /**
     * 精确按 taskType + executionPath 查找。
     *
     * @param taskType 任务类型
     * @param executionPath 执行路径标识
     * @return 匹配的一条记录，可能为 {@code null}
     */
    default ProceduralMemory findByTaskTypeAndExecutionPath(String taskType, String executionPath) {
        LambdaQueryWrapper<ProceduralMemory> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ProceduralMemory::getTaskType, taskType)
               // JSONB 不能与 VARCHAR 直接比较；路径通过绑定参数转成 JSON，不能拼接 SQL。
               .apply("execution_path = CAST({0} AS jsonb)", com.personaos.infra.JsonStringTypeHandler.databaseJson(executionPath))
               .last("LIMIT 1");
        return this.selectOne(wrapper);
    }

    /**
     * 找某任务类型下置信度最高的成功路径。
     *
     * <p>注意：未来这里需要结合 taskGoalSummary 做相似度匹配，目前仅按 taskType。</p>
     *
     * @param taskType 任务类型
     * @return 置信度最高的成功路径，可能为 {@code null}
     */
    default ProceduralMemory findTopSuccessPathByTaskType(String taskType) {
        LambdaQueryWrapper<ProceduralMemory> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ProceduralMemory::getTaskType, taskType)
               .eq(ProceduralMemory::getSuccess, true)
               .orderByDesc(ProceduralMemory::getConfidenceScore)
               .last("LIMIT 1");
        return this.selectOne(wrapper);
    }

    /**
     * 取某任务类型下置信度最高的前 N 条成功路径。
     *
     * <p>为 {@code taskGoalSummary} 相似度重排提供候选集：先按置信度取一小批高质量成功路径，
     * 再由服务层用目标摘要相似度在这批候选里挑与当前任务目标最贴近的一条。这样既保证候选质量
     * （只看成功且高置信），又能在同一 {@code taskType} 下区分不同目标（如“美妆脚本”与“数码测评脚本”）。</p>
     *
     * @param taskType 任务类型
     * @param limit 候选上限，服务层通常取 10~20 条即可，避免全表重排
     * @return 按置信度降序的成功路径候选列表，可能为空
     */
    default List<ProceduralMemory> findSuccessPathsByTaskType(String taskType, int limit) {
        LambdaQueryWrapper<ProceduralMemory> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ProceduralMemory::getTaskType, taskType)
               .eq(ProceduralMemory::getSuccess, true)
               .orderByDesc(ProceduralMemory::getConfidenceScore)
               .last("LIMIT " + Math.max(1, limit));
        return this.selectList(wrapper);
    }

    /**
     * 统计各复杂任务类型的成功率（每日复盘用）。
     *
     * <p>MyBatis-Plus 中直接用 {@code @Select} 写聚合 SQL 最清晰；排除社交回复与主人命令等轻量类型。</p>
     *
     * @return 每行包含 taskType、total、successCount 的统计结果
     */
    @Select("SELECT task_type AS \"taskType\", " +
            "COUNT(*) as total, " +
            "SUM(CASE WHEN success IS TRUE THEN 1 ELSE 0 END) AS \"successCount\" " +
            "FROM procedural_memory " +
            "WHERE task_type NOT IN ('SOCIAL_REPLY', 'OWNER_COMMAND') " +
            "GROUP BY task_type")
    List<Map<String, Object>> getSuccessStatsByTaskType();
}
