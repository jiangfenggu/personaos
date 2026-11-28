package com.personaos.research;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.personaos.dream.DreamInput;
import com.personaos.dream.DreamInputCollector;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 每日复盘生成服务。
 *
 * <p>研究 Agent 的核心业务：复用 {@link DreamInputCollector} 收集一个时间窗口内的运行事实
 * （失败任务、卡死草稿、被拒草稿、网关失败、记忆召回），做<b>零 LLM、客观中立</b>的聚合，
 * 生成一份可读的每日复盘并落库。这里不调用任何 AI、不访问外部网络，因此严格只读。</p>
 *
 * <p>刻意复用 {@code DreamInputCollector}：它本质是"运行时事实快照采集器"，做梦机制和研究
 * 复盘都需要同一份事实，避免重复写查询。两者输出不同——做梦产出洞察候选，复盘产出可读摘要。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DailyReviewService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private static final int MAX_RECENT = 60;

    private final DreamInputCollector collector;
    private final ResearchReportMapper reportMapper;
    private final List<ResearchSource> researchSources;

    /**
     * 生成并落库一个时间窗口的每日复盘。
     *
     * @param from 窗口开始时间，包含
     * @param to 窗口结束时间，不包含
     * @return 已落库的复盘报告
     */
    public ResearchReport generate(LocalDateTime from, LocalDateTime to) {
        DreamInput input = collector.collect(from, to);
        int failed = size(input.failedRuns());
        int pending = size(input.pendingDrafts());
        int rejected = size(input.rejectedDrafts());
        int gateway = size(input.gatewayFailures());
        int recall = size(input.recallLogs());
        List<ResearchItem> externalItems = collectExternalItems(from, to);

        ResearchReport report = ResearchReport.builder()
                .reportDate(from.toLocalDate())
                .windowFrom(from)
                .windowTo(to)
                .summary(buildSummary(from, to, failed, pending, rejected, gateway, recall, externalItems))
                .failedTaskCount(failed)
                .pendingDraftCount(pending)
                .rejectedDraftCount(rejected)
                .gatewayFailureCount(gateway)
                .recallCount(recall)
                .createdAt(LocalDateTime.now())
                .build();
        reportMapper.insert(report);
        log.info("[research] daily review generated date={} failed={} pending={} rejected={} gateway={}",
                report.getReportDate(), failed, pending, rejected, gateway);
        return report;
    }

    /**
     * 返回最近一份复盘，没有则返回 null。
     */
    public ResearchReport latest() {
        Page<ResearchReport> page = reportMapper.selectPage(new Page<>(1, 1),
                new LambdaQueryWrapper<ResearchReport>().orderByDesc(ResearchReport::getCreatedAt));
        return page.getRecords().isEmpty() ? null : page.getRecords().get(0);
    }

    /**
     * 返回最近若干份复盘，按生成时间倒序。
     *
     * @param limit 条数上限
     */
    public List<ResearchReport> recent(int limit) {
        int safe = Math.max(1, Math.min(limit, MAX_RECENT));
        Page<ResearchReport> page = reportMapper.selectPage(new Page<>(1, safe),
                new LambdaQueryWrapper<ResearchReport>().orderByDesc(ResearchReport::getCreatedAt));
        return page.getRecords();
    }
    /**
     * 执行内部方法 size。
     *
     * @param list 参数
     * @return 返回值
     */

    private int size(List<?> list) {
        return list == null ? 0 : list.size();
    }

    /**
     * 拼装中立风格的每日复盘正文。
     *
     * <p>只陈述事实和一句总体判断，不带人格、不做主观评价——符合系统说明"人格只用于社交回复"。</p>
     */
    private String buildSummary(LocalDateTime from, LocalDateTime to,
                                int failed, int pending, int rejected, int gateway, int recall,
                                List<ResearchItem> externalItems) {
        int anomalies = failed + pending + gateway;
        String verdict = anomalies == 0
                ? "本日系统运行平稳，无明显异常。"
                : "本日出现 " + anomalies + " 项需关注的运行异常，建议优先排查失败任务与卡死草稿。";

        return "## 系统每日复盘 " + from.format(DAY) + "\n\n"
                + "时间窗口：" + from.format(TIME) + " ~ " + to.format(TIME) + "\n\n"
                + "- 失败任务：" + failed + "\n"
                + "- 过期待审批草稿：" + pending + "\n"
                + "- 被拒草稿：" + rejected + "\n"
                + "- 网关发送失败：" + gateway + "\n"
                + "- 记忆召回次数：" + recall + "\n\n"
                + verdict
                + externalSection(externalItems);
    }

    /**
     * 从已配置来源采集外部只读研究条目。
     *
     * <p>每个来源都独立执行：某个 RSS 订阅源或未来的只读 MCP 来源抛异常时，只记录日志并跳过，
     * 每日复盘仍会基于内部运行事实继续生成。这样公网订阅源、网络或单个数据源不稳定时，
     * 不会影响系统核心复盘能力。</p>
     *
     * @param from 复盘窗口开始时间，包含该时间点
     * @param to 复盘窗口结束时间，不包含该时间点
     * @return 已采集的外部研究条目
     */
    private List<ResearchItem> collectExternalItems(LocalDateTime from, LocalDateTime to) {
        if (researchSources == null || researchSources.isEmpty()) {
            return List.of();
        }
        List<ResearchItem> items = new ArrayList<>();
        for (ResearchSource source : researchSources) {
            try {
                List<ResearchItem> collected = source.collect(from, to);
                if (collected != null) {
                    items.addAll(collected);
                }
            } catch (Exception e) {
                log.warn("[research] source failed source={} reason={}", source.sourceName(), e.getMessage());
            }
        }
        return items;
    }

    /**
     * 构建可选的外部信息段落。
     *
     * <p>外部信息只作为每日复盘的补充材料追加，不参与失败任务、草稿、网关异常等核心统计，
     * 也不改变报告落库结构。</p>
     *
     * @param externalItems 从已配置来源采集到的只读条目
     * @return Markdown 段落；没有外部条目时返回空字符串
     */
    private String externalSection(List<ResearchItem> externalItems) {
        if (externalItems == null || externalItems.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder("\n\n## 外部信息\n\n");
        for (ResearchItem item : externalItems) {
            builder.append("- ");
            if (item.sourceName() != null && !item.sourceName().isBlank()) {
                builder.append("[").append(item.sourceName()).append("] ");
            }
            builder.append(item.title() == null || item.title().isBlank() ? "未命名条目" : item.title());
            if (item.url() != null && !item.url().isBlank()) {
                builder.append(" ").append(item.url());
            }
            if (item.summary() != null && !item.summary().isBlank()) {
                builder.append("：").append(item.summary());
            }
            builder.append("\n");
        }
        return builder.toString();
    }
}
