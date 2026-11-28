package com.personaos.runtime;

import com.personaos.config.RuntimeProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Dispatcher 单轮调度契约测试。
 *
 * <p>真正的多进程原子 claim 由数据库行级锁保证，需 Testcontainers + PostgreSQL 集成测试覆盖；
 * 这里在 mock 之上验证 Dispatcher 在"领取成功 / 输掉竞争 / 缺 payload"三种情况下的分发行为。</p>
 */
class TaskDispatcherTest {

    private final TaskSnapshotStore snapshotStore = mock(TaskSnapshotStore.class);
    private final TaskWorker worker = mock(TaskWorker.class);
    private final RuntimeProperties props = new RuntimeProperties();
    private final TaskDispatcher dispatcher = new TaskDispatcher(snapshotStore, worker, props);

    @Test
    void reclaimsExpiredLeasesEveryCycle() {
        when(snapshotStore.findClaimable(anyInt())).thenReturn(List.of());

        dispatcher.runOnce();

        verify(snapshotStore).reclaimExpiredLeases(anyInt());
    }

    @Test
    void claimedTaskIsExecuted() {
        TaskState ready = readyState("t1");
        ready.setRetryCount(2);
        when(snapshotStore.findClaimable(anyInt())).thenReturn(List.of(ready));
        when(snapshotStore.tryClaim(eq("t1"), any(), any(Duration.class)))
                .thenReturn(Optional.of(ready));

        dispatcher.runOnce();

        verify(worker).runClaimed(argThat(task -> task.getRetryCount() == 2), org.mockito.ArgumentMatchers.startsWith("dispatcher:"));
    }

    @Test
    void lostClaimRaceDoesNotExecute() {
        TaskState ready = readyState("t2");
        when(snapshotStore.findClaimable(anyInt())).thenReturn(List.of(ready));
        when(snapshotStore.tryClaim(eq("t2"), any(), any(Duration.class)))
                .thenReturn(Optional.empty());

        dispatcher.runOnce();

        verify(worker, never()).runClaimed(any(), any());
    }

    @Test
    void taskWithoutPayloadIsSkippedBeforeClaim() {
        TaskState ready = readyState("t3");
        ready.setPayload(null);
        when(snapshotStore.findClaimable(anyInt())).thenReturn(List.of(ready));

        dispatcher.runOnce();

        verify(snapshotStore, never()).tryClaim(any(), any(), any());
        verify(worker, never()).runClaimed(any(), any());
    }

    private TaskState readyState(String taskId) {
        return TaskState.builder()
                .taskId(taskId)
                .taskType("SOCIAL_REPLY")
                .status(TaskStatus.READY)
                .currentStep(TaskStep.READY)
                .priority(3)
                .payload("{\"channel\":\"WECHAT\",\"fromId\":\"f\",\"fromName\":\"n\",\"content\":\"hi\"}")
                .createdAt(LocalDateTime.now())
                .build();
    }
}
