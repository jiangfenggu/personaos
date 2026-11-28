package com.personaos.dream;

import com.personaos.approval.model.DraftMessage;
import com.personaos.memory.longterm.model.MemoryRecallLog;
import com.personaos.runtime.TaskEvent;
import com.personaos.runtime.TaskRun;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 做梦机制的规则分析引擎。
 *
 * <p>第一版采用确定性规则，不调用 LLM，也不直接读写数据库。输入来自
 * {@link DreamInputCollector}，输出是一组尚未落库的 {@link DreamInsight} 候选项。
 * 这样做的目的有两个：一是规则可测试、可复现；二是所有建议都必须进入人工审核，
 * 不会在夜间任务中自动修改记忆、画像、草稿或任务。</p>
 *
 * <p>使用方式：</p>
 * <pre>{@code
 * DreamInput input = dreamInputCollector.collect(from, to);
 * List<DreamInsight> candidates = dreamEngine.analyze(input);
 * }</pre>
 *
 * @see DreamInsightService#runDream(LocalDateTime, LocalDateTime)
 */
@Component
public class DreamEngine {

    /**
     * 同一 Agent 在一个梦境窗口内失败达到该次数时生成任务失败模式洞察。
     */
    private static final int FAILURE_THRESHOLD = 2;

    /**
     * 同一收件人/渠道在一个梦境窗口内拒绝草稿达到该次数时生成拒绝模式洞察。
     */
    private static final int REJECTION_THRESHOLD = 2;

    /**
     * 同一消息通道在一个梦境窗口内发送失败达到该次数时生成网关失败模式洞察。
     */
    private static final int GATEWAY_FAILURE_THRESHOLD = 2;

    /**
     * 长期记忆召回为空达到该次数时生成记忆缺口洞察。
     */
    private static final int RECALL_GAP_THRESHOLD = 3;

    /**
     * 同一 Agent 在一个梦境窗口内成功达到该次数时生成成功模式洞察（SOP 候选）。
     *
     * <p>阈值比失败阈值高，因为"值得沉淀为可复用经验"应当比"值得排查失败"更保守：
     * 只有反复稳定成功才提炼，避免把偶发成功当成经验。</p>
     */
    private static final int SUCCESS_THRESHOLD = 3;

    /**
     * 分析一个梦境输入快照并返回候选洞察。
     *
     * <p>该方法只构造候选 {@link DreamInsight}，不会做去重和落库。去重、插入以及审核
     * 状态变更由 {@link DreamInsightService} 负责。</p>
     *
     * @param input 做梦机制输入快照，通常由 {@link DreamInputCollector} 收集
     * @return 规则命中的候选洞察列表
     */
    public List<DreamInsight> analyze(DreamInput input) {
        List<DreamInsight> insights = new ArrayList<>();
        insights.addAll(taskFailurePatterns(input));
        insights.addAll(stuckDrafts(input));
        insights.addAll(draftRejectionPatterns(input));
        insights.addAll(gatewayFailurePatterns(input));
        insights.addAll(recallGaps(input));
        insights.addAll(taskSuccessPatterns(input));
        return insights;
    }

    /**
     * 识别同一 Agent 的重复任务失败。
     *
     * <p>复杂点在于分组粒度：这里按 {@code agentName} 聚合，而不是按单个任务聚合，
     * 因为做梦机制要找的是“某类 Agent 最近整体不稳定”的模式。sourceRefs 中保留
     * {@code taskIds} 和时间窗口，方便后续回查具体任务。</p>
     */
    private List<DreamInsight> taskFailurePatterns(DreamInput input) {
        Map<String, List<TaskRun>> byAgent = input.failedRuns().stream()
                .collect(Collectors.groupingBy(run -> safe(run.getAgentName()), LinkedHashMap::new, Collectors.toList()));
        List<DreamInsight> insights = new ArrayList<>();
        byAgent.forEach((agentName, runs) -> {
            if (runs.size() >= FAILURE_THRESHOLD) {
                insights.add(insight(
                        DreamInsightType.TASK_FAILURE_PATTERN,
                        "Agent " + agentName + " 在梦境窗口内失败 " + runs.size() + " 次，建议检查任务输入、外部依赖或重试策略。",
                        Map.of("agentName", agentName, "taskIds", taskIds(runs), "from", input.from().toString(), "to", input.to().toString()),
                        Map.of("target", "runtime", "action", "review_failed_runs", "agentName", agentName),
                        0.7
                ));
            }
        });
        return insights;
    }

    /**
     * 识别超过审批截止时间仍处于待审批状态的草稿。
     *
     * <p>每个卡住的草稿都会生成一条洞察，因为处理动作通常需要指向具体
     * {@code draftId}。第一版只建议人工检查或提醒，不自动改草稿状态。</p>
     */
    private List<DreamInsight> stuckDrafts(DreamInput input) {
        return input.pendingDrafts().stream()
                .map(draft -> insight(
                        DreamInsightType.DRAFT_APPROVAL_STUCK,
                        "草稿 " + draft.getDraftId() + " 已超过审批时间仍处于 PENDING，建议提醒主人或执行过期补偿。",
                        Map.of("draftId", safe(draft.getDraftId()), "taskId", safe(draft.getTaskId()), "expiresAt", safeTime(draft.getExpiresAt())),
                        Map.of("target", "draft_message", "action", "review_pending_draft", "draftId", safe(draft.getDraftId())),
                        0.85
                ))
                .toList();
    }

    /**
     * 识别同一渠道和收件人的重复草稿拒绝。
     *
     * <p>分组键为 {@code channel:toId}。这比只按联系人或只按渠道更稳妥：同一个人
     * 在不同渠道可能有不同边界，同一个渠道也可能承载多个完全不同的联系人。</p>
     */
    private List<DreamInsight> draftRejectionPatterns(DreamInput input) {
        Map<String, List<DraftMessage>> byRecipient = input.rejectedDrafts().stream()
                .collect(Collectors.groupingBy(draft -> safe(draft.getChannel()) + ":" + safe(draft.getToId()),
                        LinkedHashMap::new, Collectors.toList()));
        List<DreamInsight> insights = new ArrayList<>();
        byRecipient.forEach((recipient, drafts) -> {
            if (drafts.size() >= REJECTION_THRESHOLD) {
                insights.add(insight(
                        DreamInsightType.DRAFT_REJECTION_PATTERN,
                        recipient + " 的草稿在梦境窗口内被拒绝 " + drafts.size() + " 次，建议检查联系人画像、语气偏好或回复边界。",
                        Map.of("recipient", recipient, "draftIds", draftIds(drafts), "from", input.from().toString(), "to", input.to().toString()),
                        Map.of("target", "memory_profile", "action", "review_contact_profile", "recipient", recipient),
                        0.72
                ));
            }
        });
        return insights;
    }

    /**
     * 识别同一消息通道上的重复网关发送失败。
     *
     * <p>网关通道来自 {@link TaskEvent#getPayload()} 中的 {@code channel} 字段。
     * 如果事件没有携带该字段，会归入 {@code UNKNOWN}，避免因脏数据导致规则中断。</p>
     */
    private List<DreamInsight> gatewayFailurePatterns(DreamInput input) {
        Map<String, List<TaskEvent>> byChannel = input.gatewayFailures().stream()
                .collect(Collectors.groupingBy(this::eventChannel, LinkedHashMap::new, Collectors.toList()));
        List<DreamInsight> insights = new ArrayList<>();
        byChannel.forEach((channel, events) -> {
            if (events.size() >= GATEWAY_FAILURE_THRESHOLD) {
                insights.add(insight(
                        DreamInsightType.GATEWAY_FAILURE_PATTERN,
                        channel + " 网关在梦境窗口内发送失败 " + events.size() + " 次，建议检查网关健康、凭据或重试策略。",
                        Map.of("channel", channel, "eventIds", eventIds(events), "from", input.from().toString(), "to", input.to().toString()),
                        Map.of("target", "message_channel", "action", "inspect_gateway", "channel", channel),
                        0.78
                ));
            }
        });
        return insights;
    }

    /**
     * 识别长期记忆召回为空的覆盖缺口。
     *
     * <p>该规则不会尝试判断“应该召回哪条记忆”，只统计空召回次数。它用于提醒后续检查
     * 用户画像、联系人记忆、入库流程或召回条件，而不是自动补写记忆。</p>
     */
    private List<DreamInsight> recallGaps(DreamInput input) {
        List<MemoryRecallLog> emptyRecalls = input.recallLogs().stream()
                .filter(log -> !StringUtils.hasText(log.getRecalledMemoryIds()))
                .toList();
        if (emptyRecalls.size() < RECALL_GAP_THRESHOLD) {
            return List.of();
        }
        return List.of(insight(
                DreamInsightType.RECALL_GAP,
                "梦境窗口内有 " + emptyRecalls.size() + " 次长期记忆召回为空，建议检查画像覆盖率或补充关键联系人记忆。",
                Map.of("recallLogIds", recallLogIds(emptyRecalls), "from", input.from().toString(), "to", input.to().toString()),
                Map.of("target", "memory", "action", "review_recall_coverage"),
                0.62
        ));
    }

    /**
     * 识别同一 Agent 的重复任务成功，作为"从成功经验学"的入口。
     *
     * <p>与失败模式相反，这里聚合 {@code successfulRuns}：当同一 Agent 在梦境窗口内成功
     * 达到阈值次数时，生成一条 {@link DreamInsightType#TASK_SUCCESS_PATTERN} 洞察，
     * 其 {@code proposedAction} 指向"把该 Agent 的成功执行路径提炼为 hypothesis_rule 候选"。
     * 系统说明模块 8 要求"从多次成功任务中提炼可复用 SOP"，这条规则是它在做梦侧的落点。</p>
     *
     * <p>本规则只生成候选建议，真正的 SOP 提炼由 {@code DreamActionExecutor} 在主人批准后
     * 委托 {@code HypothesisRuleService} 完成，做梦阶段不直接写规则库。</p>
     */
    private List<DreamInsight> taskSuccessPatterns(DreamInput input) {
        Map<String, List<TaskRun>> byAgent = input.successfulRuns().stream()
                .collect(Collectors.groupingBy(run -> safe(run.getAgentName()), LinkedHashMap::new, Collectors.toList()));
        List<DreamInsight> insights = new ArrayList<>();
        byAgent.forEach((agentName, runs) -> {
            if (!StringUtils.hasText(agentName)) {
                return;
            }
            if (runs.size() >= SUCCESS_THRESHOLD) {
                insights.add(insight(
                        DreamInsightType.TASK_SUCCESS_PATTERN,
                        "Agent " + agentName + " 在梦境窗口内成功 " + runs.size() + " 次，建议把其稳定成功路径提炼为可复用 SOP 候选。",
                        Map.of("agentName", agentName, "taskIds", taskIds(runs), "from", input.from().toString(), "to", input.to().toString()),
                        Map.of("target", "hypothesis_rule", "action", "distill_sop", "agentName", agentName),
                        0.65
                ));
            }
        });
        return insights;
    }

    /**
     * 构造一条待审核洞察候选。
     *
     * <p>所有规则都通过该方法统一设置 {@code PENDING_REVIEW}，确保夜间任务只生成可审查
     * 的建议，不直接执行建议动作。sourceRefs 用于追溯事实，proposedAction 用于告诉
     * 后续人工或自动化编排“可以考虑做什么”。</p>
     *
     * @param type 洞察类型
     * @param summary 面向用户/维护者的摘要
     * @param sourceRefs 原始事实引用
     * @param proposedAction 建议动作，当前不会自动执行
     * @param confidence 规则置信度，约定范围为 0.0 到 1.0
     * @return 待审核洞察候选
     */
    private DreamInsight insight(DreamInsightType type,
                                 String summary,
                                 Map<String, Object> sourceRefs,
                                 Map<String, Object> proposedAction,
                                 double confidence) {
        return DreamInsight.builder()
                .insightType(type.name())
                .sourceRefs(sourceRefs)
                .summary(summary)
                .proposedAction(proposedAction)
                .confidence(confidence)
                .reviewStatus(DreamReviewStatus.PENDING_REVIEW.name())
                .createdAt(LocalDateTime.now())
                .build();
    }

    /**
     * 提取失败任务 ID 并去重，用于写入 {@code source_refs.taskIds}。
     */
    private List<String> taskIds(List<TaskRun> runs) {
        return runs.stream().map(TaskRun::getTaskId).filter(StringUtils::hasText).distinct().toList();
    }

    /**
     * 提取草稿 ID 并去重，用于写入 {@code source_refs.draftIds}。
     */
    private List<String> draftIds(List<DraftMessage> drafts) {
        return drafts.stream().map(DraftMessage::getDraftId).filter(StringUtils::hasText).distinct().toList();
    }

    /**
     * 提取事件 ID，用于写入 {@code source_refs.eventIds}。
     */
    private List<Long> eventIds(List<TaskEvent> events) {
        return events.stream().map(TaskEvent::getId).toList();
    }

    /**
     * 提取记忆召回日志 ID，用于写入 {@code source_refs.recallLogIds}。
     */
    private List<Long> recallLogIds(List<MemoryRecallLog> logs) {
        return logs.stream().map(MemoryRecallLog::getId).toList();
    }

    /**
     * 从任务事件 payload 中读取消息通道。
     *
     * <p>事件 payload 可能为空或缺少 {@code channel}，因此这里返回 {@code UNKNOWN}
     * 作为稳定分组键，避免规则分析阶段抛出空指针异常。</p>
     */
    private String eventChannel(TaskEvent event) {
        if (event.getPayload() == null) {
            return "UNKNOWN";
        }
        Object channel = event.getPayload().get("channel");
        return channel == null ? "UNKNOWN" : String.valueOf(channel);
    }

    /**
     * 把可空字符串转换为空字符串，保证 {@link Map#of(Object, Object)} 不会收到 null。
     */
    private String safe(String value) {
        return value == null ? "" : value;
    }

    /**
     * 把可空时间转换为字符串，保证 {@link Map#of(Object, Object)} 不会收到 null。
     */
    private String safeTime(LocalDateTime value) {
        return value == null ? "" : value.toString();
    }
}
