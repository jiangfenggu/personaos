package com.personaos.runtime;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 长任务断点持久化服务。
 *
 * <p>Agent 每完成一个可恢复步骤，就把步骤结果写入本服务。任务重跑时可以先读取最新断点，
 * 决定从脚本生成、视频审批、发布审批或其他业务步骤恢复，避免重复调用 AI 或重复创建审批。</p>
 */
@Service
@RequiredArgsConstructor
public class TaskCheckpointStore {

    /** 步骤已经完成。 */
    public static final String STATUS_DONE = "DONE";
    /** 步骤已经发起外部审批，任务处于挂起等待状态。 */
    public static final String STATUS_SUSPENDED = "SUSPENDED";
    /** 步骤执行失败。 */
    public static final String STATUS_FAILED = "FAILED";

    private final TaskCheckpointMapper mapper;

    /**
     * 保存或更新一个步骤断点。
     *
     * <p>{@code task_id + step_key} 有唯一约束，因此同一步骤重复写入会更新原断点。
     * 这让 Agent 在重试时可以幂等地刷新恢复信息，而不会产生多条互相冲突的业务进度。</p>
     *
     * @param taskId 任务 ID
     * @param agentName Agent 名称
     * @param stepKey 当前业务步骤键
     * @param status 断点状态
     * @param payload 步骤结果载荷
     * @param nextStepKey 建议恢复的下一步骤
     * @return 已保存的断点
     */
    public TaskCheckpoint save(String taskId, String agentName, String stepKey,
                               String status, Map<String, Object> payload, String nextStepKey) {
        validate(taskId, agentName, stepKey, status);
        TaskCheckpoint existing = find(taskId, stepKey);
        LocalDateTime now = LocalDateTime.now();
        TaskCheckpoint checkpoint = existing == null
                ? TaskCheckpoint.builder().createdAt(now).build()
                : existing;
        checkpoint.setTaskId(taskId);
        checkpoint.setAgentName(agentName);
        checkpoint.setStepKey(stepKey);
        checkpoint.setStatus(status);
        checkpoint.setPayload(payload == null ? Map.of() : Map.copyOf(payload));
        checkpoint.setNextStepKey(nextStepKey);
        checkpoint.setUpdatedAt(now);
        if (existing == null) {
            mapper.insert(checkpoint);
        } else {
            mapper.updateById(checkpoint);
        }
        return checkpoint;
    }

    /**
     * 查找某个任务步骤的断点。
     *
     * @param taskId 任务 ID
     * @param stepKey 步骤键
     * @return 存在则返回断点，不存在则返回 null
     */
    public TaskCheckpoint find(String taskId, String stepKey) {
        if (!StringUtils.hasText(taskId) || !StringUtils.hasText(stepKey)) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<TaskCheckpoint>()
                .eq(TaskCheckpoint::getTaskId, taskId)
                .eq(TaskCheckpoint::getStepKey, stepKey)
                .last("LIMIT 1"));
    }

    /**
     * 返回任务的所有断点，按更新时间倒序。
     *
     * @param taskId 任务 ID
     * @return 断点列表
     */
    public List<TaskCheckpoint> listByTask(String taskId) {
        if (!StringUtils.hasText(taskId)) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<TaskCheckpoint>()
                .eq(TaskCheckpoint::getTaskId, taskId)
                .orderByDesc(TaskCheckpoint::getUpdatedAt));
    }
    /**
     * 校验参数合法性。
     *
     * @param taskId 参数
     * @param agentName 参数
     * @param stepKey 参数
     * @param status 参数
     */

    private void validate(String taskId, String agentName, String stepKey, String status) {
        if (!StringUtils.hasText(taskId)) {
            throw new IllegalArgumentException("taskId 不能为空");
        }
        if (!StringUtils.hasText(agentName)) {
            throw new IllegalArgumentException("agentName 不能为空");
        }
        if (!StringUtils.hasText(stepKey)) {
            throw new IllegalArgumentException("stepKey 不能为空");
        }
        if (!StringUtils.hasText(status)) {
            throw new IllegalArgumentException("status 不能为空");
        }
    }
}
