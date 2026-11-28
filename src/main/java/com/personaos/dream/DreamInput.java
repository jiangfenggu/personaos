package com.personaos.dream;

import com.personaos.approval.model.DraftMessage;
import com.personaos.memory.longterm.model.MemoryRecallLog;
import com.personaos.runtime.TaskEvent;
import com.personaos.runtime.TaskRun;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 做梦规则引擎的一次分析输入快照。
 *
 * <p>{@link DreamInputCollector} 会按时间窗口把运行时、审批、网关和记忆模块中的
 * 事实查询出来并组装成本 record；{@link DreamEngine#analyze(DreamInput)} 只依赖这个
 * 快照做规则分析，不直接访问数据库。这样可以让做梦规则保持可测试、可复现。</p>
 *
 * @param from 本次梦境窗口开始时间，包含该时间点
 * @param to 本次梦境窗口结束时间，不包含该时间点；过期草稿判断也以该时间作为当前时间
 * @param failedRuns 窗口内失败的任务运行记录，来自 {@code task_run}
 * @param successfulRuns 窗口内成功的任务运行记录，来自 {@code task_run}；用于从成功经验提炼 SOP
 * @param pendingDrafts 截止 {@code to} 已过期但仍待审批的草稿，来自 {@code draft_message}
 * @param rejectedDrafts 窗口内被拒绝的草稿，来自 {@code draft_message}
 * @param gatewayFailures 窗口内网关发送失败事件，来自 {@code task_event}
 * @param recallLogs 窗口内长期记忆召回日志，来自 {@code memory_recall_log}
 */
public record DreamInput(
        LocalDateTime from,
        LocalDateTime to,
        List<TaskRun> failedRuns,
        List<TaskRun> successfulRuns,
        List<DraftMessage> pendingDrafts,
        List<DraftMessage> rejectedDrafts,
        List<TaskEvent> gatewayFailures,
        List<MemoryRecallLog> recallLogs
) {
}
