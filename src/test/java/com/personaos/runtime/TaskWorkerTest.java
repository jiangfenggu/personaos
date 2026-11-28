package com.personaos.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.agent.AgentRunResult;
import com.personaos.agent.AgentWorker;
import com.personaos.agent.OwnerCommandAgentWorker;
import com.personaos.agent.TaskRunContext;
import com.personaos.approval.service.DraftService;
import com.personaos.channel.MessageDeliveryService;
import com.personaos.config.RuntimeProperties;
import com.personaos.owner.OwnerIdentityService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import static org.mockito.ArgumentMatchers.*;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.when;

class TaskWorkerTest {

    private final TaskQueue queue = mock(TaskQueue.class);
    private final AgentWorker socialAgentWorker = mock(AgentWorker.class);
    private final DraftService draftService = mock(DraftService.class);
    private final MessageDeliveryService messageDeliveryService = mock(MessageDeliveryService.class);
    private final OwnerIdentityService ownerIdentityService = mock(OwnerIdentityService.class);
    private final OwnerCommandAgentWorker ownerCommandAgentWorker =
            new OwnerCommandAgentWorker(draftService, messageDeliveryService, ownerIdentityService);
    private final TaskSnapshotStore snapshotStore = mock(TaskSnapshotStore.class);
    private final TaskRunStore taskRunStore = mock(TaskRunStore.class);
    private final TaskWorker worker = new TaskWorker(
            queue, List.of(socialAgentWorker, ownerCommandAgentWorker), snapshotStore, taskRunStore);
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void allowCurrentClaim() {
        when(snapshotStore.renewLease(any(), any(), any())).thenReturn(true);
        when(snapshotStore.finishClaim(any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
    }

    @Test
    void socialReplyTaskMovesToSuspendedWhenDraftAwaitsApproval() throws Exception {
        TaskMessage task = task("task-1", "SOCIAL_REPLY", payload("friend_001", "friend", "hello"));
        when(snapshotStore.tryClaim(eq("task-1"), any(), any(Duration.class)))
                .thenReturn(Optional.of(state("task-1", TaskStatus.RUNNING)));
        when(socialAgentWorker.supports(any(TaskRunContext.class))).thenReturn(true);
        when(socialAgentWorker.agentName()).thenReturn("social");
        when(taskRunStore.start(task, "social")).thenReturn(run("task-1"));
        when(socialAgentWorker.run(any(TaskRunContext.class)))
                .thenReturn(AgentRunResult.awaitingApproval("draft-1"));

        worker.processTask(task);

        // 领取已由 tryClaim 原子完成（READY -> RUNNING），这里只验证执行后的业务流转。
        verify(snapshotStore).finishClaim(eq("task-1"), startsWith("worker:"), eq(TaskStatus.SUSPENDED), eq(TaskStep.AWAITING_APPROVAL),
                eq("draft awaiting owner approval"), eq("draft-1"), isNull());
        var contextCaptor = org.mockito.ArgumentCaptor.forClass(TaskRunContext.class);
        verify(socialAgentWorker).run(contextCaptor.capture());
        String leaseOwner = contextCaptor.getValue().leaseOwner();
        org.junit.jupiter.api.Assertions.assertTrue(leaseOwner.startsWith("worker:"));
        verify(snapshotStore).finishClaim(eq("task-1"), eq(leaseOwner), eq(TaskStatus.SUSPENDED),
                eq(TaskStep.AWAITING_APPROVAL), any(), any(), any());
        verify(taskRunStore).finish(any(TaskRun.class), any(String.class), any(), any());
    }

    @Test
    void socialReplyTaskKeepsRiskSuspensionWithoutSendingMessage() throws Exception {
        TaskMessage task = task("task-2", "SOCIAL_REPLY", payload("friend_001", "friend", "pay now"));
        when(snapshotStore.tryClaim(eq("task-2"), any(), any(Duration.class)))
                .thenReturn(Optional.of(state("task-2", TaskStatus.RUNNING)));
        when(socialAgentWorker.supports(any(TaskRunContext.class))).thenReturn(true);
        when(socialAgentWorker.agentName()).thenReturn("social");
        when(taskRunStore.start(task, "social")).thenReturn(run("task-2"));
        when(socialAgentWorker.run(any(TaskRunContext.class)))
                .thenReturn(AgentRunResult.suspended(TaskStep.RISK_REVIEW, "financial operation"));

        worker.processTask(task);

        verify(snapshotStore).finishClaim(eq("task-2"), startsWith("worker:"), eq(TaskStatus.SUSPENDED), eq(TaskStep.RISK_REVIEW),
                eq("financial operation"), isNull(), isNull());
        verifyNoInteractions(messageDeliveryService);
    }

    @Test
    void ownerCommandTaskSendsResultAndMarksDone() throws Exception {
        when(ownerIdentityService.ownerIdFor("WECHAT")).thenReturn("owner");
        TaskMessage task = task("task-3", "OWNER_COMMAND", payload("owner", "owner", "y draft1"));
        when(snapshotStore.tryClaim(eq("task-3"), any(), any(Duration.class)))
                .thenReturn(Optional.of(state("task-3", TaskStatus.RUNNING)));
        when(taskRunStore.start(task, "owner-command")).thenReturn(run("task-3"));
        when(draftService.handleOwnerCommand("WECHAT", "owner", "y draft1")).thenReturn("sent");

        worker.processTask(task);

        verify(messageDeliveryService).send("WECHAT", "owner", "sent", "owner-command-task-3");
        verify(snapshotStore).finishClaim(eq("task-3"), startsWith("worker:"), eq(TaskStatus.DONE), eq(TaskStep.COMPLETED), eq("sent"), isNull(), isNull());
        verify(taskRunStore).finish(any(TaskRun.class), any(String.class), any(), any());
    }

    @Test
    void taskThatCannotBeClaimedIsSkipped() throws Exception {
        TaskMessage task = task("task-4", "SOCIAL_REPLY", payload("friend_001", "friend", "hello"));
        when(snapshotStore.tryClaim(eq("task-4"), any(), any(Duration.class)))
                .thenReturn(Optional.empty());

        worker.processTask(task);

        // 领取失败（已被他人领取或不可领取）时，不应执行任何业务或运行记录。
        verifyNoInteractions(socialAgentWorker, messageDeliveryService, taskRunStore);
    }

    @Test
    void failedTaskRequeuePersistsRetryCountBeforeMarkingReady() throws Exception {
        TaskMessage task = task("task-5", "SOCIAL_REPLY", payload("friend_001", "friend", "hello"));
        when(snapshotStore.tryClaim(eq("task-5"), any(), any(Duration.class)))
                .thenReturn(Optional.of(state("task-5", TaskStatus.RUNNING)));
        when(socialAgentWorker.supports(any(TaskRunContext.class))).thenReturn(true);
        when(socialAgentWorker.agentName()).thenReturn("social");
        when(taskRunStore.start(task, "social")).thenReturn(run("task-5"));
        when(socialAgentWorker.run(any(TaskRunContext.class))).thenThrow(new RuntimeException("boom"));
        when(queue.canRetry(task)).thenReturn(true);
        when(queue.pushRetry(task)).thenReturn(true);

        worker.processTask(task);

        // DB 先行：prepareRetry（事务内记账 + READY）必须发生在 Redis 推送之前。
        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(snapshotStore, queue);
        inOrder.verify(snapshotStore).finishClaim(eq("task-5"), startsWith("worker:"), eq(TaskStatus.READY), eq(TaskStep.RETRY_QUEUED), eq("boom"), isNull(), eq(1));
        inOrder.verify(queue).pushRetry(task);
    }

    @Test
    void redisPushFailureAfterPrepareRetryDoesNotFailTask() throws Exception {
        TaskMessage task = task("task-6", "SOCIAL_REPLY", payload("friend_001", "friend", "hello"));
        when(snapshotStore.tryClaim(eq("task-6"), any(), any(Duration.class)))
                .thenReturn(Optional.of(state("task-6", TaskStatus.RUNNING)));
        when(socialAgentWorker.supports(any(TaskRunContext.class))).thenReturn(true);
        when(socialAgentWorker.agentName()).thenReturn("social");
        when(taskRunStore.start(task, "social")).thenReturn(run("task-6"));
        when(socialAgentWorker.run(any(TaskRunContext.class))).thenThrow(new RuntimeException("boom"));
        when(queue.canRetry(task)).thenReturn(true);
        when(queue.pushRetry(task)).thenReturn(false);

        worker.processTask(task);

        // Redis 推送失败只是唤醒延迟：任务已 READY，不应被标 FAILED。
        verify(snapshotStore).finishClaim(eq("task-6"), startsWith("worker:"), eq(TaskStatus.READY), eq(TaskStep.RETRY_QUEUED), eq("boom"), isNull(), eq(1));
        verify(snapshotStore, org.mockito.Mockito.never())
                .updateStatus(eq("task-6"), eq(TaskStatus.FAILED), any(), any());
    }

    @Test
    void exhaustedRetryBudgetMarksTaskFailed() throws Exception {
        TaskMessage task = task("task-7", "SOCIAL_REPLY", payload("friend_001", "friend", "hello"));
        when(snapshotStore.tryClaim(eq("task-7"), any(), any(Duration.class)))
                .thenReturn(Optional.of(state("task-7", TaskStatus.RUNNING)));
        when(socialAgentWorker.supports(any(TaskRunContext.class))).thenReturn(true);
        when(socialAgentWorker.agentName()).thenReturn("social");
        when(taskRunStore.start(task, "social")).thenReturn(run("task-7"));
        when(socialAgentWorker.run(any(TaskRunContext.class))).thenThrow(new RuntimeException("boom"));
        when(queue.canRetry(task)).thenReturn(false);

        worker.processTask(task);

        verify(snapshotStore).finishClaim(eq("task-7"), startsWith("worker:"), eq(TaskStatus.FAILED), eq(TaskStep.FAILED), eq("boom"), isNull(), isNull());
        verify(queue, org.mockito.Mockito.never()).pushRetry(any());
    }

    @Test
    void runClaimedUsesLeaseOwnerWhenSendingHeartbeat() throws Exception {
        RuntimeProperties properties = new RuntimeProperties();
        properties.getDispatcher().setLeaseSeconds(1);
        properties.getWorker().setHeartbeatIntervalMs(100);
        TaskWorker heartbeatWorker = new TaskWorker(
                queue, List.of(socialAgentWorker), snapshotStore, taskRunStore, properties);
        TaskMessage task = task("task-lease", "SOCIAL_REPLY", payload("friend_001", "friend", "hello"));
        when(socialAgentWorker.supports(any(TaskRunContext.class))).thenReturn(true);
        when(socialAgentWorker.agentName()).thenReturn("social");
        when(taskRunStore.start(task, "social")).thenReturn(run("task-lease"));
        when(socialAgentWorker.run(any(TaskRunContext.class))).thenAnswer(invocation -> {
            Thread.sleep(260);
            return AgentRunResult.done("done");
        });
        when(snapshotStore.renewLease(eq("task-lease"), eq("dispatcher"), any(Duration.class)))
                .thenReturn(true);

        try {
            heartbeatWorker.runClaimed(task, "dispatcher");
        } finally {
            heartbeatWorker.shutdown();
        }

        verify(snapshotStore, timeout(1000).atLeastOnce())
                .renewLease(eq("task-lease"), eq("dispatcher"), any(Duration.class));
        verify(snapshotStore).finishClaim("task-lease", "dispatcher", TaskStatus.DONE, TaskStep.COMPLETED, "done", null, null);
    }

    @Test
    void lostLeasePreventsExecution() throws Exception {
        when(snapshotStore.renewLease(any(), any(), any())).thenReturn(false);
        worker.runClaimed(task("lost", "SOCIAL_REPLY", payload("f", "f", "hi")), "old-claim");
        verify(socialAgentWorker, org.mockito.Mockito.never()).run(any());
        verify(snapshotStore, org.mockito.Mockito.never()).finishClaim(any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(taskRunStore);
    }

    @Test
    void lostClaimAtCommitCannotRequeueOrReportSuccess() throws Exception {
        TaskMessage task = task("stale", "SOCIAL_REPLY", payload("f", "f", "hi"));
        when(socialAgentWorker.supports(any())).thenReturn(true);
        when(socialAgentWorker.agentName()).thenReturn("social");
        when(socialAgentWorker.run(any())).thenReturn(AgentRunResult.done("old result"));
        when(taskRunStore.start(task, "social")).thenReturn(run("stale"));
        when(snapshotStore.finishClaim(any(), any(), any(), any(), any(), any(), any())).thenReturn(false);
        worker.runClaimed(task, "old-claim");
        verify(taskRunStore).finish(any(), eq("LEASE_LOST"), eq("old result"), isNull());
        verify(queue, org.mockito.Mockito.never()).pushRetry(any());
    }

    @Test
    void failureFromOldClaimCannotPushRetrySignal() throws Exception {
        TaskMessage task = task("stale", "SOCIAL_REPLY", payload("f", "f", "hi"));
        when(socialAgentWorker.supports(any())).thenReturn(true);
        when(socialAgentWorker.agentName()).thenReturn("social");
        when(socialAgentWorker.run(any())).thenThrow(new IllegalStateException("old failure"));
        when(queue.canRetry(task)).thenReturn(true);
        when(snapshotStore.finishClaim(any(), any(), any(), any(), any(), any(), any())).thenReturn(false);
        worker.runClaimed(task, "old-claim");
        verify(queue, org.mockito.Mockito.never()).pushRetry(any());
    }

    @Test
    void runRecordFailureStillReleasesClaimThroughRetryAccounting() throws Exception {
        TaskMessage task = task("audit-failure", "SOCIAL_REPLY", payload("f", "f", "hi"));
        when(socialAgentWorker.supports(any())).thenReturn(true);
        when(socialAgentWorker.agentName()).thenReturn("social");
        when(taskRunStore.start(task, "social")).thenThrow(new IllegalStateException("db error"));
        when(queue.canRetry(task)).thenReturn(true);
        worker.runClaimed(task, "claim-1");
        verify(socialAgentWorker, org.mockito.Mockito.never()).run(any());
        verify(snapshotStore).finishClaim("audit-failure", "claim-1", TaskStatus.READY,
                TaskStep.RETRY_QUEUED, "db error", null, 1);
        verify(queue).pushRetry(task);
    }

    private TaskMessage task(String taskId, String type, String payload) {
        return TaskMessage.builder()
                .taskId(taskId)
                .taskType(type)
                .priority(3)
                .payload(payload)
                .createdAt(LocalDateTime.now())
                .retryCount(0)
                .build();
    }

    private String payload(String fromId, String fromName, String content) throws Exception {
        return mapper.writeValueAsString(new TaskQueue.SocialPayload(fromId, fromName, content));
    }

    private TaskState state(String taskId, TaskStatus status) {
        return TaskState.builder()
                .taskId(taskId)
                .taskType("SOCIAL_REPLY")
                .status(status)
                .currentStep(TaskStep.RUNNING)
                .createdAt(LocalDateTime.now())
                .build();
    }

    private TaskRun run(String taskId) {
        return TaskRun.builder()
                .taskId(taskId)
                .runId(java.util.UUID.randomUUID())
                .agentName("test")
                .attempt(1)
                .status(TaskRunStore.STATUS_RUNNING)
                .startedAt(LocalDateTime.now())
                .build();
    }
}
