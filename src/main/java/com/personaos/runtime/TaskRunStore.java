package com.personaos.runtime;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 任务运行记录写入服务。
 *
 * <p>Worker 每次真正领取并执行任务时，都先创建一条 {@code task_run}；执行结束、挂起、
 * 失败或重新入队时再关闭它。这样控制台可以区分“任务当前状态”和“某次尝试发生了什么”。</p>
 *
 * @since 0.0.1
 */
@Service
@RequiredArgsConstructor
public class TaskRunStore {

    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_FINISHED = "FINISHED";
    public static final String OUTCOME_SUCCESS = "SUCCESS";
    public static final String OUTCOME_FAILED = "FAILED";
    public static final String OUTCOME_SUSPENDED = "SUSPENDED";
    public static final String OUTCOME_REQUEUED = "REQUEUED";
    public static final String OUTCOME_SKIPPED = "SKIPPED";

    private final TaskRunMapper mapper;

    /**
     * 创建一条运行记录。
     *
     * @param task 任务队列消息
     * @param agentName 实际处理该任务的 Agent 或内置处理器名称
     * @return 新创建的运行记录
     */
    public TaskRun start(TaskMessage task, String agentName) {
        LocalDateTime now = LocalDateTime.now();
        TaskRun run = TaskRun.builder()
                .runId(UUID.randomUUID())
                .taskId(task.getTaskId())
                .agentName(StringUtils.hasText(agentName) ? agentName : "unknown")
                .attempt(task.getRetryCount() + 1)
                .status(STATUS_RUNNING)
                .startedAt(now)
                .lastHeartbeatAt(now)
                .metadata(Map.of(
                        "taskType", task.getTaskType(),
                        "priority", task.getPriority(),
                        "retryCount", task.getRetryCount()
                ))
                .build();
        mapper.insert(run);
        return run;
    }

    /**
     * 关闭一条运行记录。
     *
     * @param run 运行记录
     * @param outcome 运行结果
     * @param summary 结果摘要
     * @param errorMessage 错误信息，可为空
     */
    public void finish(TaskRun run, String outcome, String summary, String errorMessage) {
        if (run == null) {
            return;
        }

        run.setStatus(STATUS_FINISHED);
        run.setOutcome(outcome);
        run.setSummary(summary);
        run.setErrorMessage(errorMessage);
        run.setEndedAt(LocalDateTime.now());
        mapper.updateById(run);
    }

    /**
     * 按任务 ID 查询最近的运行记录。
     *
     * <p>控制台主要需要查看一个任务最近执行了多少次、每次由谁处理、结果如何，
     * 所以这里统一按开始时间倒序返回，并在服务层限制最大返回条数，
     * 避免外部接口一次把整张运行审计表读出来。</p>
     *
     * @param taskId 任务 ID
     * @param limit 返回条数上限
     * @return 最近运行记录列表；taskId 为空时返回空列表
     */
    public List<TaskRun> listByTaskId(String taskId, int limit) {
        if (!StringUtils.hasText(taskId)) {
            return List.of();
        }

        Page<TaskRun> page = new Page<>(1, normalizeLimit(limit));
        Page<TaskRun> result = mapper.selectPage(page, new LambdaQueryWrapper<TaskRun>()
                .eq(TaskRun::getTaskId, taskId)
                .orderByDesc(TaskRun::getStartedAt));
        return result.getRecords();
    }

    /**
     * 统一约束查询条数，避免调用方传入过大的 limit。
     *
     * @param limit 原始条数
     * @return 安全范围内的条数
     */
    private long normalizeLimit(int limit) {
        if (limit <= 0) {
            return 20;
        }
        return Math.min(limit, 100);
    }
}
