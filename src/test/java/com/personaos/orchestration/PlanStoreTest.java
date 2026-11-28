package com.personaos.orchestration;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.personaos.agent.TaskRunContext;
import com.personaos.runtime.TaskSnapshotStore;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlanStoreTest {

    private final TaskPlanMapper planMapper = mock(TaskPlanMapper.class);
    private final TaskPlanStepMapper stepMapper = mock(TaskPlanStepMapper.class);
    private final TaskSnapshotStore snapshots = mock(TaskSnapshotStore.class);
    private final PlanStore store = new PlanStore(planMapper, stepMapper, snapshots);
    private final TaskRunContext context = new TaskRunContext("task-1", "RESEARCH_PIPELINE", "{}", 0, "lease-1");

    private void activeStep(TaskPlanStep step) {
        when(stepMapper.selectById(step.getId())).thenReturn(step);
        when(planMapper.selectById(step.getPlanId())).thenReturn(TaskPlan.builder()
                .id(step.getPlanId()).taskId("task-1").status(TaskPlan.STATUS_ACTIVE).build());
    }

    private static final PlanDefinition TWO_STEPS = new PlanDefinition("RESEARCH_PIPELINE", List.of(
            PlanDefinition.StepTemplate.of("s1", TaskPlanStep.TYPE_INTERNAL, Map.of("action", "daily_review")),
            new PlanDefinition.StepTemplate("s2", TaskPlanStep.TYPE_AI_CALL, Map.of(), 2)
    ));

    @Test
    void concurrentCreatorReadsWinnerWithoutCreatingDuplicateSteps() {
        var winner = TaskPlan.builder().id(8L).taskId("same-task").build();
        when(planMapper.selectOne(any())).thenReturn(null, winner);
        when(planMapper.insertIfAbsent(any())).thenReturn(0);
        assertEquals(8L, store.findOrCreate("same-task", TWO_STEPS).orElseThrow().getId());
        verify(stepMapper, never()).insert(any(TaskPlanStep.class));
    }

    @Test
    void findOrCreateInsertsPlanWithOrderedSteps() {
        when(planMapper.selectOne(any())).thenReturn(null);
        when(planMapper.insertIfAbsent(any(TaskPlan.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, TaskPlan.class).setId(7L);
            return 1;
        });

        Optional<TaskPlan> plan = store.findOrCreate("task-1", TWO_STEPS);

        assertTrue(plan.isPresent());
        ArgumentCaptor<TaskPlanStep> captor = ArgumentCaptor.forClass(TaskPlanStep.class);
        verify(stepMapper, times(2)).insert(captor.capture());
        List<TaskPlanStep> steps = captor.getAllValues();
        assertEquals(1, steps.get(0).getStepOrder());
        assertEquals("s1", steps.get(0).getStepKey());
        assertEquals(2, steps.get(1).getStepOrder());
        assertEquals(2, steps.get(1).getMaxRetries());
        assertEquals(TaskPlanStep.STATUS_PENDING, steps.get(0).getStatus());
    }

    @Test
    void findOrCreateReturnsExistingPlanWithoutInsert() {
        TaskPlan existing = TaskPlan.builder().id(3L).taskId("task-1")
                .status(TaskPlan.STATUS_ACTIVE).build();
        when(planMapper.selectOne(any())).thenReturn(existing);

        Optional<TaskPlan> plan = store.findOrCreate("task-1", TWO_STEPS);

        assertTrue(plan.isPresent());
        assertEquals(3L, plan.get().getId());
        verify(planMapper, never()).insertIfAbsent(any(TaskPlan.class));
        verify(stepMapper, never()).insert(any(TaskPlanStep.class));
    }

    @Test
    void findOrCreateWithoutDefinitionStaysEmpty() {
        when(planMapper.selectOne(any())).thenReturn(null);

        assertTrue(store.findOrCreate("task-x", null).isEmpty());
        verify(planMapper, never()).insertIfAbsent(any(TaskPlan.class));
    }

    @Test
    void failStepWithRemainingBudgetSchedulesRetry() {
        TaskPlanStep step = TaskPlanStep.builder()
                .id(11L).planId(5L).stepKey("s2").retryCount(0).maxRetries(2)
                .status(TaskPlanStep.STATUS_RUNNING).build();
        when(stepMapper.resetForRetry(11L)).thenReturn(1);
        activeStep(step);
        when(stepMapper.failRunning(11L, "boom")).thenReturn(1);

        assertTrue(store.failStep(context, step, "boom"));

        // 预算未耗尽：不判死计划。
        verify(planMapper, never()).updateById(any(TaskPlan.class));
    }

    @Test
    void failStepWithExhaustedBudgetMarksPlanFailed() {
        TaskPlanStep step = TaskPlanStep.builder()
                .id(12L).planId(5L).stepKey("s2").retryCount(1).maxRetries(2)
                .status(TaskPlanStep.STATUS_RUNNING).build();
        when(stepMapper.resetForRetry(12L)).thenReturn(0);
        activeStep(step);
        when(stepMapper.failRunning(12L, "boom")).thenReturn(1);
        when(planMapper.updateById(any(TaskPlan.class))).thenReturn(1);

        assertFalse(store.failStep(context, step, "boom"));

        ArgumentCaptor<TaskPlan> captor = ArgumentCaptor.forClass(TaskPlan.class);
        verify(planMapper).updateById(captor.capture());
        assertEquals(TaskPlan.STATUS_FAILED, captor.getValue().getStatus());
    }

    @Test
    void claimStepDelegatesToConditionalUpdate() {
        activeStep(TaskPlanStep.builder().id(9L).planId(5L).status(TaskPlanStep.STATUS_PENDING).build());
        when(stepMapper.claimStep(9L)).thenReturn(1);
        assertTrue(store.claimStep(context, 9L));
        when(stepMapper.claimStep(9L)).thenReturn(0);
        assertFalse(store.claimStep(context, 9L));
    }

    @Test
    void lostLeasePreventsEveryStepWriteAndPlanCompletion() {
        var step = TaskPlanStep.builder().id(9L).planId(5L).build();
        doThrow(new IllegalStateException("lease lost")).when(snapshots).requireActiveClaim("task-1", "lease-1");
        assertThrows(IllegalStateException.class, () -> store.claimStep(context, 9L));
        assertThrows(IllegalStateException.class, () -> store.completeStep(context, step, Map.of("stale", true)));
        assertThrows(IllegalStateException.class, () -> store.failStep(context, step, "late failure"));
        assertThrows(IllegalStateException.class, () -> store.suspendStep(context, 9L, "approval"));
        assertThrows(IllegalStateException.class, () -> store.markPlanStatus(context, 5L, TaskPlan.STATUS_DONE));
        verifyNoInteractions(stepMapper, planMapper);
    }

    @Test
    void leaseFromAnotherTaskCannotAuthorizeStepWrites() {
        var step = TaskPlanStep.builder().id(9L).planId(5L).status(TaskPlanStep.STATUS_RUNNING).build();
        when(stepMapper.selectById(9L)).thenReturn(step);
        when(planMapper.selectById(5L)).thenReturn(TaskPlan.builder().taskId("other-task")
                .status(TaskPlan.STATUS_ACTIVE).build());
        assertThrows(IllegalStateException.class, () -> store.completeStep(context, step, Map.of()));
        verify(stepMapper, never()).completeRunning(any(), any());
    }

    @Test
    void completedStepRejectsLateFailureInsteadOfResettingIt() {
        var step = TaskPlanStep.builder().id(9L).planId(5L).status(TaskPlanStep.STATUS_DONE).build();
        activeStep(step);
        when(stepMapper.failRunning(9L, "late")).thenReturn(0);
        assertThrows(IllegalStateException.class, () -> store.failStep(context, step, "late"));
        verify(stepMapper, never()).resetForRetry(any());
    }

    @Test
    void planCannotCompleteWithUnfinishedSteps() {
        when(planMapper.selectById(5L)).thenReturn(TaskPlan.builder().taskId("task-1")
                .status(TaskPlan.STATUS_ACTIVE).build());
        when(stepMapper.selectCount(any())).thenReturn(1L);
        assertThrows(IllegalStateException.class, () -> store.markPlanStatus(context, 5L, TaskPlan.STATUS_DONE));
        verify(planMapper, never()).updateById(any(TaskPlan.class));
    }

    @Test
    void recoveryOfRunningStepStillChecksLease() {
        activeStep(TaskPlanStep.builder().id(9L).planId(5L).status(TaskPlanStep.STATUS_RUNNING).build());
        assertTrue(store.claimStep(context, 9L));
        verify(snapshots).requireActiveClaim("task-1", "lease-1");
        verify(stepMapper, never()).claimStep(any());
    }
}
