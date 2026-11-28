package com.personaos.dream;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.approval.mapper.DraftMessageMapper;
import com.personaos.approval.model.DraftMessage;
import com.personaos.memory.longterm.mapper.MemoryRecallLogMapper;
import com.personaos.memory.longterm.model.MemoryRecallLog;
import com.personaos.runtime.TaskEvent;
import com.personaos.runtime.TaskEventMapper;
import com.personaos.runtime.TaskRun;
import com.personaos.runtime.TaskRunMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 收集做梦机制需要分析的事实数据。
 *
 * <p>该组件是数据库和规则引擎之间的边界：它负责从 {@code task_run}、
 * {@code task_event}、{@code draft_message}、{@code memory_recall_log} 中读取有限数量
 * 的事实，并组装成 {@link DreamInput}。后续 {@link DreamEngine} 只看输入快照，
 * 不直接感知数据库表结构。</p>
 *
 * <p>使用位置：{@link DreamInsightService#runDream(LocalDateTime, LocalDateTime)}
 * 会调用 {@link #collect(LocalDateTime, LocalDateTime)}，手动触发和定时任务最终都会走到这里。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DreamInputCollector {

    /**
     * 每类事实最多读取的行数。
     *
     * <p>做梦机制是夜间/离线复盘能力，不应该因为历史数据量过大拖慢主应用。
     * 这里给每个查询设置上限，保证第一版规则分析的内存和 SQL 开销可控。
     * 如果后续要做全量统计，应改成分页或聚合查询，而不是简单调大该值。</p>
     */
    private static final int MAX_ROWS = 500;

    private final TaskRunMapper taskRunMapper;
    private final TaskEventMapper taskEventMapper;
    private final DraftMessageMapper draftMessageMapper;
    private final MemoryRecallLogMapper memoryRecallLogMapper;

    /**
     * 收集一个时间窗口内的梦境输入。
     *
     * @param from 窗口开始时间，包含
     * @param to 窗口结束时间，不包含；过期草稿查询把它作为当前时间
     * @return 可交给 {@link DreamEngine#analyze(DreamInput)} 的输入快照
     */
    public DreamInput collect(LocalDateTime from, LocalDateTime to) {
        return new DreamInput(
                from,
                to,
                warnIfTruncated("failedRuns", failedRuns(from, to)),
                warnIfTruncated("successfulRuns", successfulRuns(from, to)),
                warnIfTruncated("pendingDrafts", pendingDrafts(to)),
                warnIfTruncated("rejectedDrafts", rejectedDrafts(from, to)),
                warnIfTruncated("gatewayFailures", gatewayFailures(from, to)),
                warnIfTruncated("recallLogs", recallLogs(from, to))
        );
    }

    /**
     * 当某类事实的查询结果达到 {@link #MAX_ROWS} 上限时告警。
     *
     * <p>每类查询都用 {@code LIMIT MAX_ROWS} 兜底，避免异常大窗口一次拉爆内存。但达到上限意味着
     * 这一类事实<b>可能被截断</b>——本轮做梦看到的不是全量，可能漏掉尚未纳入的失败/拒绝/网关事件。
     * 当前本机数据量远小于上限，属未雨绸缪；一旦持续触顶，应把该类查询改为分页或聚合，而不是简单调大上限。</p>
     *
     * @param category 事实类别名，用于日志定位是哪一类被截断
     * @param rows 查询结果
     * @param <T> 行类型
     * @return 原样返回 {@code rows}，仅在命中上限时额外记一条 WARN
     */
    private <T> List<T> warnIfTruncated(String category, List<T> rows) {
        if (rows != null && rows.size() >= MAX_ROWS) {
            log.warn("[做梦] {} 命中查询上限 {} 条，本轮输入可能被截断、分析未覆盖全量；如持续出现应改为分页查询",
                    category, MAX_ROWS);
        }
        return rows;
    }

    /**
     * 查询窗口内失败的任务运行记录。
     *
     * <p>这些记录用于 {@link DreamInsightType#TASK_FAILURE_PATTERN}。规则引擎会按
     * {@code agentName} 分组，判断某个 Agent 是否在同一窗口内连续暴露失败模式。</p>
     */
    private List<TaskRun> failedRuns(LocalDateTime from, LocalDateTime to) {
        return taskRunMapper.selectList(new LambdaQueryWrapper<TaskRun>()
                .eq(TaskRun::getOutcome, "FAILED")
                .ge(TaskRun::getStartedAt, from)
                .lt(TaskRun::getStartedAt, to)
                .orderByDesc(TaskRun::getStartedAt)
                .last("LIMIT " + MAX_ROWS));
    }

    /**
     * 查询窗口内成功的任务运行记录。
     *
     * <p>这些记录用于 {@link DreamInsightType#TASK_SUCCESS_PATTERN}。做梦不只从失败学，
     * 也要从成功学：规则引擎按 {@code agentName + taskType} 分组，识别"某类任务被反复成功执行"
     * 的稳定模式，据此提炼可复用的执行经验（SOP）候选。</p>
     */
    private List<TaskRun> successfulRuns(LocalDateTime from, LocalDateTime to) {
        return taskRunMapper.selectList(new LambdaQueryWrapper<TaskRun>()
                .eq(TaskRun::getOutcome, "SUCCESS")
                .ge(TaskRun::getStartedAt, from)
                .lt(TaskRun::getStartedAt, to)
                .orderByDesc(TaskRun::getStartedAt)
                .last("LIMIT " + MAX_ROWS));
    }

    /**
     * 查询已经过期但仍在等待审批的草稿。
     *
     * <p>这里不按 {@code from} 过滤，因为一个更早创建的草稿只要截止到 {@code now}
     * 仍然卡住，就应该被夜间复盘发现。结果用于
     * {@link DreamInsightType#DRAFT_APPROVAL_STUCK}。</p>
     */
    private List<DraftMessage> pendingDrafts(LocalDateTime now) {
        return draftMessageMapper.selectList(new LambdaQueryWrapper<DraftMessage>()
                .eq(DraftMessage::getStatus, "PENDING")
                .lt(DraftMessage::getExpiresAt, now)
                .orderByAsc(DraftMessage::getExpiresAt)
                .last("LIMIT " + MAX_ROWS));
    }

    /**
     * 查询窗口内被拒绝的草稿。
     *
     * <p>这些记录用于 {@link DreamInsightType#DRAFT_REJECTION_PATTERN}。规则引擎会按
     * {@code channel + toId} 分组，识别某个联系人或通道上的语气/边界问题。</p>
     */
    private List<DraftMessage> rejectedDrafts(LocalDateTime from, LocalDateTime to) {
        return draftMessageMapper.selectList(new LambdaQueryWrapper<DraftMessage>()
                .eq(DraftMessage::getStatus, "REJECTED")
                .ge(DraftMessage::getHandledAt, from)
                .lt(DraftMessage::getHandledAt, to)
                .orderByDesc(DraftMessage::getHandledAt)
                .last("LIMIT " + MAX_ROWS));
    }

    /**
     * 查询窗口内网关发送失败事件。
     *
     * <p>当前约定 {@code task_event.kind = gateway_send_failed} 表示消息网关发送失败。
     * 事件 payload 中的 {@code channel} 会在 {@link DreamEngine} 中提取，用于生成
     * {@link DreamInsightType#GATEWAY_FAILURE_PATTERN}。</p>
     */
    private List<TaskEvent> gatewayFailures(LocalDateTime from, LocalDateTime to) {
        return taskEventMapper.selectList(new LambdaQueryWrapper<TaskEvent>()
                .eq(TaskEvent::getKind, "gateway_send_failed")
                .ge(TaskEvent::getCreatedAt, from)
                .lt(TaskEvent::getCreatedAt, to)
                .orderByDesc(TaskEvent::getCreatedAt)
                .last("LIMIT " + MAX_ROWS));
    }

    /**
     * 查询窗口内的长期记忆召回日志。
     *
     * <p>这些日志用于发现 {@link DreamInsightType#RECALL_GAP}。规则引擎会检查
     * {@code recalledMemoryIds} 是否为空，以识别“系统尝试召回但没有找到长期记忆”的场景。</p>
     */
    private List<MemoryRecallLog> recallLogs(LocalDateTime from, LocalDateTime to) {
        return memoryRecallLogMapper.selectList(new LambdaQueryWrapper<MemoryRecallLog>()
                .ge(MemoryRecallLog::getCreatedAt, from)
                .lt(MemoryRecallLog::getCreatedAt, to)
                .orderByDesc(MemoryRecallLog::getCreatedAt)
                .last("LIMIT " + MAX_ROWS));
    }
}
