package com.personaos.orchestration;

import com.personaos.agent.AgentRunResult;
import com.personaos.agent.TaskRunContext;
import com.personaos.runtime.TaskStatus;
import com.personaos.runtime.TaskTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlanExecutorTest {

    private final PlanStore planStore = mock(PlanStore.class);
    private final PlanDefinitionRegistry registry = new PlanDefinitionRegistry();
    private final StepRunner internalRunner = mock(StepRunner.class);
    private final StepRunner aiRunner = mock(StepRunner.class);
    private PlanExecutor executor;

    private final TaskPlan plan = TaskPlan.builder()
            .id(1L).taskId("task-1").status(TaskPlan.STATUS_ACTIVE).build();

    @BeforeEach
    void setUp() {
        when(internalRunner.stepType()).thenReturn(TaskPlanStep.TYPE_INTERNAL);
        when(aiRunner.stepType()).thenReturn(TaskPlanStep.TYPE_AI_CALL);
        executor = new PlanExecutor(planStore, registry, List.of(internalRunner, aiRunner));
        when(planStore.findOrCreate(eq("task-1"), any())).thenReturn(Optional.of(plan));
    }

    private TaskRunContext context() {
        return new TaskRunContext("task-1", TaskTypes.RESEARCH_PIPELINE, "{}", 0, "lease-1");
    }

    private TaskPlanStep step(long id, int order, String key, String type, String status) {
        return TaskPlanStep.builder()
                .id(id).planId(1L).stepOrder(order).stepKey(key).stepType(type)
                .status(status).retryCount(0).maxRetries(1)
                .inputJson(Map.of()).build();
    }

    @Test
    void runsAllStepsAndPassesOutputForward() throws Exception {
        TaskPlanStep s1 = step(11L, 1, "s1", TaskPlanStep.TYPE_INTERNAL, TaskPlanStep.STATUS_PENDING);
        TaskPlanStep s2 = step(12L, 2, "s2", TaskPlanStep.TYPE_AI_CALL, TaskPlanStep.STATUS_PENDING);
        when(planStore.listSteps(1L)).thenReturn(List.of(s1, s2));
        when(planStore.claimStep(context(), 11L)).thenReturn(true);
        when(planStore.claimStep(context(), 12L)).thenReturn(true);
        when(internalRunner.run(any())).thenReturn(
                StepRunner.StepResult.done(Map.of("summary", "复盘内容")));
        when(aiRunner.run(any())).thenAnswer(invocation -> {
            StepRunner.StepRunContext ctx = invocation.getArgument(0);
            // 上一步输出以 prev 注入
            Map<?, ?> prev = (Map<?, ?>) ctx.input().get("prev");
            assertEquals("复盘内容", prev.get("summary"));
            return StepRunner.StepResult.done(Map.of("text", "建议"));
        });

        AgentRunResult result = executor.run(context());

        assertEquals(TaskStatus.DONE, result.status());
        verify(planStore).completeStep(eq(context()), eq(s1), eq(Map.of("summary", "复盘内容")));
        verify(planStore).completeStep(eq(context()), eq(s2), eq(Map.of("text", "建议")));
        verify(planStore).markPlanStatus(context(), 1L, TaskPlan.STATUS_DONE);
    }

    @Test
    void resumeSkipsDoneStepsAndReloadsOutputFromDb() throws Exception {
        TaskPlanStep s1 = step(11L, 1, "s1", TaskPlanStep.TYPE_INTERNAL, TaskPlanStep.STATUS_DONE);
        s1.setOutputJson(Map.of("summary", "库里读回的输出"));
        TaskPlanStep s2 = step(12L, 2, "s2", TaskPlanStep.TYPE_AI_CALL, TaskPlanStep.STATUS_PENDING);
        when(planStore.listSteps(1L)).thenReturn(List.of(s1, s2));
        when(planStore.claimStep(context(), 12L)).thenReturn(true);
        when(aiRunner.run(any())).thenAnswer(invocation -> {
            StepRunner.StepRunContext ctx = invocation.getArgument(0);
            Map<?, ?> prev = (Map<?, ?>) ctx.input().get("prev");
            assertEquals("库里读回的输出", prev.get("summary"));
            return StepRunner.StepResult.done(Map.of("text", "建议"));
        });

        AgentRunResult result = executor.run(context());

        assertEquals(TaskStatus.DONE, result.status());
        // 已 DONE 的步骤不再执行、不再占位。
        verify(internalRunner, never()).run(any());
        verify(planStore, never()).claimStep(context(), 11L);
    }

    @Test
    void failedStepWithBudgetThrowsRetryException() throws Exception {
        TaskPlanStep s1 = step(11L, 1, "s1", TaskPlanStep.TYPE_INTERNAL, TaskPlanStep.STATUS_PENDING);
        when(planStore.listSteps(1L)).thenReturn(List.of(s1));
        when(planStore.claimStep(context(), 11L)).thenReturn(true);
        when(internalRunner.run(any())).thenReturn(StepRunner.StepResult.failed("boom"));
        when(planStore.failStep(eq(context()), eq(s1), anyString())).thenReturn(true);

        // 步骤已回 PENDING：抛出让 TaskWorker 走任务级 requeue 驱动下一轮。
        assertThrows(PlanExecutor.PlanStepRetryException.class, () -> executor.run(context()));
    }

    @Test
    void failedStepWithoutBudgetFailsTask() throws Exception {
        TaskPlanStep s1 = step(11L, 1, "s1", TaskPlanStep.TYPE_INTERNAL, TaskPlanStep.STATUS_PENDING);
        when(planStore.listSteps(1L)).thenReturn(List.of(s1));
        when(planStore.claimStep(context(), 11L)).thenReturn(true);
        when(internalRunner.run(any())).thenReturn(StepRunner.StepResult.failed("boom"));
        when(planStore.failStep(eq(context()), eq(s1), anyString())).thenReturn(false);

        AgentRunResult result = executor.run(context());

        assertEquals(TaskStatus.FAILED, result.status());
    }

    @Test
    void suspendedStepShortCircuitsAsSuspended() {
        TaskPlanStep s1 = step(11L, 1, "s1", TaskPlanStep.TYPE_APPROVAL_GATE, TaskPlanStep.STATUS_SUSPENDED);
        when(planStore.listSteps(1L)).thenReturn(List.of(s1));

        AgentRunResult result = executor.run(context());

        assertEquals(TaskStatus.SUSPENDED, result.status());
    }

    @Test
    void lostClaimStopsWithoutExecuting() throws Exception {
        TaskPlanStep s1 = step(11L, 1, "s1", TaskPlanStep.TYPE_INTERNAL, TaskPlanStep.STATUS_PENDING);
        when(planStore.listSteps(1L)).thenReturn(List.of(s1));
        when(planStore.claimStep(context(), 11L)).thenReturn(false);

        assertThrows(PlanExecutor.PlanStepRetryException.class, () -> executor.run(context()));

        // 重新调度读回最新状态，避免没有唤醒事件的永久挂起。
        verify(internalRunner, never()).run(any());
    }

    @Test
    void planAlreadyDoneReturnsImmediately() {
        plan.setStatus(TaskPlan.STATUS_DONE);

        AgentRunResult result = executor.run(context());

        assertEquals(TaskStatus.DONE, result.status());
        verify(planStore, never()).listSteps(any());
    }

    @Test
    void cancelledPlanDoesNotRunOrBecomeDone() throws Exception {
        plan.setStatus(TaskPlan.STATUS_CANCELLED);
        assertEquals(TaskStatus.FAILED, executor.run(context()).status());
        verify(planStore, never()).listSteps(any());
        verify(internalRunner, never()).run(any());
    }

    @Test
    void nullRunnerOutcomeUsesPersistedStepRetry() throws Exception {
        TaskPlanStep s1 = step(11L, 1, "s1", TaskPlanStep.TYPE_INTERNAL, TaskPlanStep.STATUS_PENDING);
        when(planStore.listSteps(1L)).thenReturn(List.of(s1));
        when(planStore.claimStep(context(), 11L)).thenReturn(true);
        when(internalRunner.run(any())).thenReturn(null);
        when(planStore.failStep(eq(context()), eq(s1), anyString())).thenReturn(true);
        assertThrows(PlanExecutor.PlanStepRetryException.class, () -> executor.run(context()));
        verify(planStore).failStep(context(), s1, "runner returned no outcome");
    }

    @Test
    void runningRecoveryMustRevalidateLeaseBeforeRunner() throws Exception {
        TaskPlanStep s1 = step(11L, 1, "s1", TaskPlanStep.TYPE_INTERNAL, TaskPlanStep.STATUS_RUNNING);
        when(planStore.listSteps(1L)).thenReturn(List.of(s1));
        when(planStore.claimStep(context(), 11L)).thenThrow(new IllegalStateException("lease lost"));
        assertThrows(IllegalStateException.class, () -> executor.run(context()));
        verify(internalRunner, never()).run(any());
    }

    @Test
    void supportsOnlyRegisteredTaskTypes() {
        assertTrue(executor.supports(context()));
        assertEquals(false, executor.supports(
                new TaskRunContext("t", TaskTypes.SOCIAL_REPLY, "{}", 0)));
    }
}
