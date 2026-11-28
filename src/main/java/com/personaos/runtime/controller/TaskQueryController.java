package com.personaos.runtime.controller;

import com.personaos.runtime.TaskEvent;
import com.personaos.runtime.TaskCheckpoint;
import com.personaos.runtime.TaskNotFoundException;
import com.personaos.runtime.TaskQueryService;
import com.personaos.runtime.TaskRun;
import com.personaos.runtime.TaskState;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 任务查询接口。
 *
 * <p>先补齐控制台当前最缺的三类只读能力：
 * 当前任务快照、最近运行记录、最近事件时间线。
 * 这一层不做任何状态流转，只负责稳定暴露观测面。</p>
 *
 * @since 0.0.1
 */
@RestController
@RequestMapping("/api/tasks")
@RequiredArgsConstructor
public class TaskQueryController {

    private final TaskQueryService taskQueryService;

    /**
     * 列出最近任务快照。
     *
     * @param status 状态过滤，可为空
     * @param taskType 任务类型过滤，可为空
     * @param limit 返回条数，默认 50
     * @return 任务状态视图列表
     */
    @GetMapping
    public List<TaskStateView> listTasks(@RequestParam(required = false) String status,
                                         @RequestParam(required = false) String taskType,
                                         @RequestParam(defaultValue = "50") int limit) {
        return taskQueryService.listRecentTasks(status, taskType, limit).stream()
                .map(TaskStateView::from)
                .toList();
    }

    /**
     * 查询任务当前快照。
     *
     * @param taskId 任务 ID
     * @return 当前快照视图
     */
    @GetMapping("/{taskId}")
    public TaskStateView getTask(@PathVariable String taskId) {
        return TaskStateView.from(taskQueryService.getTask(taskId));
    }

    /**
     * 查询任务最近运行记录。
     *
     * @param taskId 任务 ID
     * @param limit 返回条数，默认 20
     * @return 运行记录视图列表
     */
    @GetMapping("/{taskId}/runs")
    public List<TaskRunView> listRuns(@PathVariable String taskId,
                                      @RequestParam(defaultValue = "20") int limit) {
        return taskQueryService.listRuns(taskId, limit).stream()
                .map(TaskRunView::from)
                .toList();
    }

    /**
     * 查询任务最近事件时间线。
     *
     * @param taskId 任务 ID
     * @param limit 返回条数，默认 50
     * @return 事件视图列表
     */
    @GetMapping("/{taskId}/events")
    public List<TaskEventView> listEvents(@PathVariable String taskId,
                                          @RequestParam(defaultValue = "50") int limit) {
        return taskQueryService.listEvents(taskId, limit).stream()
                .map(TaskEventView::from)
                .toList();
    }

    /**
     * 查询任务业务断点。
     *
     * @param taskId 任务 ID
     * @return 断点视图列表
     */
    @GetMapping("/{taskId}/checkpoints")
    public List<TaskCheckpointView> listCheckpoints(@PathVariable String taskId) {
        return taskQueryService.listCheckpoints(taskId).stream()
                .map(TaskCheckpointView::from)
                .toList();
    }

    /**
     * 把任务不存在统一映射成 404。
     *
     * @param exception 任务不存在异常
     * @return 标准错误响应
     */
    @ExceptionHandler(TaskNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleTaskNotFound(TaskNotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                "code", "TASK_NOT_FOUND",
                "message", exception.getMessage()
        ));
    }

    /**
     * 任务快照接口视图。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleBadRequest(IllegalArgumentException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                "code", "BAD_REQUEST",
                "message", exception.getMessage()
        ));
    }

    public record TaskStateView(
            String taskId,
            String taskType,
            String status,
            String currentStep,
            String fromId,
            String fromName,
            String content,
            String draftId,
            String errorMessage,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {

        /**
         * 持久化实体转接口视图。
         *
         * @param state 任务快照实体
         * @return 任务快照视图
         */
        static TaskStateView from(TaskState state) {
            return new TaskStateView(
                    state.getTaskId(),
                    state.getTaskType(),
                    state.getStatus() == null ? null : state.getStatus().getValue(),
                    state.getCurrentStep() == null ? null : state.getCurrentStep().getValue(),
                    state.getFromId(),
                    state.getFromName(),
                    state.getContent(),
                    state.getDraftId(),
                    state.getErrorMessage(),
                    state.getCreatedAt(),
                    state.getUpdatedAt()
            );
        }
    }

    /**
     * 任务运行记录接口视图。
     */
    public record TaskRunView(
            UUID runId,
            String taskId,
            String agentName,
            Integer attempt,
            String status,
            String outcome,
            String summary,
            String errorMessage,
            Map<String, Object> metadata,
            LocalDateTime startedAt,
            LocalDateTime lastHeartbeatAt,
            LocalDateTime endedAt
    ) {

        /**
         * 运行实体转接口视图。
         *
         * @param run 运行实体
         * @return 运行记录视图
         */
        static TaskRunView from(TaskRun run) {
            return new TaskRunView(
                    run.getRunId(),
                    run.getTaskId(),
                    run.getAgentName(),
                    run.getAttempt(),
                    run.getStatus(),
                    run.getOutcome(),
                    run.getSummary(),
                    run.getErrorMessage(),
                    run.getMetadata(),
                    run.getStartedAt(),
                    run.getLastHeartbeatAt(),
                    run.getEndedAt()
            );
        }
    }

    /**
     * 任务事件接口视图。
     */
    public record TaskEventView(
            Long id,
            String taskId,
            UUID runId,
            String kind,
            Map<String, Object> payload,
            String operator,
            LocalDateTime createdAt
    ) {

        /**
         * 事件实体转接口视图。
         *
         * @param event 事件实体
         * @return 事件视图
         */
        static TaskEventView from(TaskEvent event) {
            return new TaskEventView(
                    event.getId(),
                    event.getTaskId(),
                    event.getRunId(),
                    event.getKind(),
                    event.getPayload(),
                    event.getOperator(),
                    event.getCreatedAt()
            );
        }
    }

    /**
     * 任务断点接口视图。
     */
    public record TaskCheckpointView(
            Long id,
            String taskId,
            String agentName,
            String stepKey,
            String status,
            Map<String, Object> payload,
            String nextStepKey,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {

        /**
         * 断点实体转接口视图。
         *
         * @param checkpoint 断点实体
         * @return 断点视图
         */
        static TaskCheckpointView from(TaskCheckpoint checkpoint) {
            return new TaskCheckpointView(
                    checkpoint.getId(),
                    checkpoint.getTaskId(),
                    checkpoint.getAgentName(),
                    checkpoint.getStepKey(),
                    checkpoint.getStatus(),
                    checkpoint.getPayload(),
                    checkpoint.getNextStepKey(),
                    checkpoint.getCreatedAt(),
                    checkpoint.getUpdatedAt()
            );
        }
    }
}
