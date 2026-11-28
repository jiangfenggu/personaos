package com.personaos.dream;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 从持久状态恢复待执行和过期的幂等动作；不会重新审批或执行外部工具。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DreamActionRecoveryJob {
    private final DreamActionStore store;
    private final DreamInsightService service;

    /** 每分钟扫描，单条失败不阻塞其他洞察，FAILED 记录等待人工显式重试。 */
    @Scheduled(fixedDelayString = "${personaos.dream.recovery-interval-ms:60000}",
            initialDelayString = "${personaos.dream.recovery-interval-ms:60000}")
    public void recover() {
        for (DreamInsight insight : store.recoverable()) {
            try {
                service.executePending(insight.getId());
            } catch (Exception e) {
                log.warn("[dream-recovery] failed insightId={}", insight.getId(), e);
            }
        }
    }
}
