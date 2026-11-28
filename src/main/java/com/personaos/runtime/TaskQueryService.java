package com.personaos.runtime;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;

/**
 * 任务只读查询服务。
 *
 * <p>运行时写路径已经收口在 task snapshot / run / event 三类 store，
 * 控制台查询也应该通过一个统一入口读取，避免 Controller 自己拼装多表规则。</p>
 *
 * @since 0.0.1
 */
@Service
@RequiredArgsConstructor
public class TaskQueryService {

    private final TaskSnapshotStore taskSnapshotStore;
    private final TaskRunStore taskRunStore;
    private final TaskEventStore taskEventStore;
    private final TaskCheckpointStore taskCheckpointStore;

    /**
     * 查询任务当前快照。
     *
     * @param taskId 任务 ID
     * @return 当前快照；不存在时抛出异常
     */
    public TaskState getTask(String taskId) {
        return requireTask(taskId);
    }
    /**
     * 查询最近任务列表。
     *
     * @param status 状态过滤，可为空
     * @param taskType 任务类型过滤，可为空
     * @param limit 条数上限
     * @return 任务状态列表
     */

    public List<TaskState> listRecentTasks(String status, String taskType, int limit) {
        return taskSnapshotStore.listRecent(parseStatus(status), taskType, limit);
    }

    /**
     * 查询任务最近运行记录。
     *
     * @param taskId 任务 ID
     * @param limit 返回条数上限
     * @return 运行记录列表
     */
    public List<TaskRun> listRuns(String taskId, int limit) {
        requireTask(taskId);
        return taskRunStore.listByTaskId(taskId, limit);
    }

    /**
     * 查询任务最近事件时间线。
     *
     * @param taskId 任务 ID
     * @param limit 返回条数上限
     * @return 事件列表
     */
    public List<TaskEvent> listEvents(String taskId, int limit) {
        requireTask(taskId);
        return taskEventStore.listByTaskId(taskId, limit);
    }

    /**
     * 查询任务业务断点。
     *
     * <p>断点用于恢复 Agent 内部业务进度，例如内容 Agent 已生成脚本但正在等待视频工具审批。
     * 控制台读取这些信息后，可以直接判断任务下次应从哪个步骤继续。</p>
     *
     * @param taskId 任务 ID
     * @return 任务断点列表
     */
    public List<TaskCheckpoint> listCheckpoints(String taskId) {
        requireTask(taskId);
        return taskCheckpointStore.listByTask(taskId);
    }

    /**
     * 确认任务存在。
     *
     * @param taskId 任务 ID
     * @return 任务快照
     */
    private TaskState requireTask(String taskId) {
        if (!StringUtils.hasText(taskId)) {
            throw new TaskNotFoundException(taskId);
        }
        TaskState state = taskSnapshotStore.load(taskId);
        if (state == null) {
            throw new TaskNotFoundException(taskId);
        }
        return state;
    }
    /**
     * 解析输入数据（Status）。
     *
     * @param status 参数
     * @return 返回值
     */

    private TaskStatus parseStatus(String status) {
        if (!StringUtils.hasText(status)) {
            return null;
        }
        try {
            return TaskStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown task status: " + status);
        }
    }
}
