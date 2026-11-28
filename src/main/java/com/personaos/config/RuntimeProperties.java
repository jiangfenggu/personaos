package com.personaos.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 运行时调度与 Worker 配置。
 *
 * <p>绑定前缀 {@code personaos.runtime}，控制 Redis 快路消费者与 PostgreSQL
 * Dispatcher 的并发、轮询与租约参数。字段缺省值保证开箱可跑。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.runtime")
public class RuntimeProperties {

    private Worker worker = new Worker();
    private Dispatcher dispatcher = new Dispatcher();

    /**
     * Worker 消费者配置。
     */
    @Data
    public static class Worker {
        /** 是否启用 Redis 快路消费者。关闭后仍可由 Dispatcher 走 PostgreSQL 恢复路。 */
        private boolean enabled = true;
        /** Worker 并发执行线程数。 */
        private int threadPoolSize = 3;
        /** Redis 队列空轮询间隔毫秒。 */
        private long pollIntervalMs = 100;
        /**
         * 运行中任务租约心跳间隔毫秒。
         *
         * <p>该值只表达期望上限，实际执行时会被 {@code leaseSeconds / 3} 截断，
         * 防止配置过大导致长任务在正常运行时被 Dispatcher 当成过期任务回收。</p>
         */
        private long heartbeatIntervalMs = 60000;
    }

    /**
     * PostgreSQL 任务调度器配置。
     *
     * <p>Dispatcher 让运行时可恢复：周期扫描 task_snapshot 中的 READY 任务并原子领取，
     * 同时回收 lease 过期的 RUNNING 任务。Redis 仅作为唤醒信号。</p>
     */
    @Data
    public static class Dispatcher {
        /** 是否启用 DB 扫描调度。关闭后退回纯 Redis 队列模式（不可恢复）。 */
        private boolean enabled = true;
        /** 扫描间隔毫秒。 */
        private long scanIntervalMs = 5000;
        /** 任务租约时长秒。worker 与 dispatcher 领取任务时共用该值。 */
        private int leaseSeconds = 300;
        /** 每轮扫描领取/回收的最大任务数。 */
        private int batchSize = 20;
    }
}
