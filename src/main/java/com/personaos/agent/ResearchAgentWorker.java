package com.personaos.agent;

import com.personaos.research.DailyReviewService;
import com.personaos.research.ResearchReport;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.RiskLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 研究 Agent（第三条 Agent lane，第一个主动产出价值的 Agent）。
 *
 * <p>它处理 {@code RESEARCH_DAILY_REVIEW} 任务：对系统内部运行事实做一次只读聚合，
 * 生成每日复盘并落库。严格只读（{@link RiskLevel#L1_READ_PRIVATE}）——不发消息、
 * 不写外部系统、不需要主人审批，因此可以自动运行。</p>
 *
 * <p>它的存在同时验证了多 Agent 调度：{@link AgentDescriptor} + Dispatcher 能在
 * 社交、主人命令之外承载新的 lane，而无需在 {@code TaskWorker} 里加任务类型分支。</p>
 *
 * <p>当前"研究"仅覆盖内部运行事实。系统说明里的外部信息感知（网页/热点/知识图谱）
 * 需等只读 MCP / RAG 层就绪后接入，那时本 Agent 的 lane 不变、只扩展数据源。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ResearchAgentWorker implements AgentWorker {

    /**
     * 内部方法 AgentDescriptor。
     */

    private static final AgentDescriptor DESCRIPTOR = new AgentDescriptor(
            "research",
            "research",
            Set.of(TaskTypes.RESEARCH_DAILY_REVIEW),
            1,
            RiskLevel.L1_READ_PRIVATE,
            false,
            Set.of()
    );

    /** 默认复盘最近 24 小时。 */
    private static final int DEFAULT_WINDOW_HOURS = 24;

    private final DailyReviewService dailyReviewService;
    /**
     * 返回研究 Agent 的能力描述符。
     *
     * @return 描述符
     */

    @Override
    public AgentDescriptor descriptor() {
        return DESCRIPTOR;
    }
    /**
     * 执行研究/复盘类任务。
     *
     * @param context 任务运行上下文
     * @return 运行结果
     */

    @Override
    public AgentRunResult run(TaskRunContext context) {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = to.minusHours(DEFAULT_WINDOW_HOURS);
        ResearchReport report = dailyReviewService.generate(from, to);
        log.info("[Agent:{}] 每日复盘已生成 | id:{} date:{}",
                agentName(), report.getId(), report.getReportDate());
        return AgentRunResult.done("research daily review generated for " + report.getReportDate());
    }
}
