package com.personaos.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 研究 Agent 配置。
 *
 * <p>外部研究源默认关闭。这样在用户没有配置网络来源时，系统仍保持原来的"只复盘内部运行事实"
 * 行为，也避免应用启动或定时任务依赖外部网络可用性。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.research")
public class ResearchProperties {

    /** 每日研究任务的 cron 表达式。 */
    private String cron = "0 0 7 * * *";

    /** 外部只读研究源配置。 */
    private External external = new External();

    /**
     * 外部来源采集配置。
     *
     * <p>这组配置单独收口，是为了让定时复盘在外部采集未开启、未配置或网络不可用时，
     * 仍然可以基于内部运行事实稳定生成报告。</p>
     */
    @Data
    public static class External {
        /** 是否允许外部研究源运行。默认关闭，避免本地开发和启动时产生网络依赖。 */
        private boolean enabled = false;
        /** 单次每日复盘最多追加的外部条目数量。 */
        private int maxItems = 8;
        /** 单个外部请求的 HTTP 超时时间，单位毫秒。 */
        private int timeoutMs = 5000;
        /** 已配置的 RSS/Atom 订阅源列表。 */
        private List<RssFeed> rssFeeds = new ArrayList<>();
    }

    /**
     * 一个用于只读研究采集的 RSS 或 Atom 订阅源配置。
     */
    @Data
    public static class RssFeed {
        /** 展示在日报中的来源名称；为空时使用 URL 作为来源名。 */
        private String name;
        /** RSS 或 Atom 订阅源 URL。 */
        private String url;
        /** 该订阅源是否参与采集。 */
        private boolean enabled = true;
    }
}
