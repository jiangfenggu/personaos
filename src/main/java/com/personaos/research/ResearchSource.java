package com.personaos.research;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 研究 Agent 使用的只读信息源接口。
 *
 * <p>信息源可以读取公开订阅源、内部数据库或已批准的 L1 只读工具，但不能写外部系统，
 * 也不能执行需要主人审批的动作。实现方应当保持"只读、可失败、可跳过"：无数据时返回空列表，
 * 发生明确故障时抛出清晰异常。{@link DailyReviewService} 会隔离单个来源的失败，
 * 因此一个订阅源或未来某个只读工具不可用时，不会阻断整份每日复盘。</p>
 */
public interface ResearchSource {

    /**
     * 返回用于日志和报告展示的来源名称。
     *
     * @return 人类可读的来源名称
     */
    String sourceName();

    /**
     * 采集指定时间窗口内的只读研究条目。
     *
     * @param from 复盘窗口开始时间，包含该时间点
     * @param to 复盘窗口结束时间，不包含该时间点
     * @return 采集到的研究条目，通常按新到旧排列
     */
    List<ResearchItem> collect(LocalDateTime from, LocalDateTime to);
}
