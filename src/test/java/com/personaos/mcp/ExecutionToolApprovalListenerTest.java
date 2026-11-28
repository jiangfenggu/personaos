package com.personaos.mcp;
import com.personaos.runtime.*;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Early and duplicate approval events must not rerun external tools or overwrite running work. */
class ExecutionToolApprovalListenerTest {
    @Test void successfulApprovalCompletesOnlySuspendedTask() {
        var snapshots = mock(TaskSnapshotStore.class);
        var state = new TaskState(); state.setTaskType(TaskTypes.EXECUTION_TOOL_CALL);
        when(snapshots.load("task")).thenReturn(state);
        when(snapshots.transitionFrom(eq("task"), eq(TaskStatus.SUSPENDED), eq(TaskStatus.RESUMED), any(), any())).thenReturn(true);
        when(snapshots.transitionFrom(eq("task"), eq(TaskStatus.RESUMED), eq(TaskStatus.DONE), any(), any())).thenReturn(true);
        new ExecutionToolApprovalListener(snapshots).onDecision(new ToolApprovalDecisionEvent(1L, "write", "task", "execution", "EXECUTED", true, "done"));
        verify(snapshots).transitionFrom(eq("task"), eq(TaskStatus.RESUMED), eq(TaskStatus.DONE), any(), any());
    }
    @Test void earlyResultDoesNotForceRunningTaskToDone() {
        var snapshots = mock(TaskSnapshotStore.class);
        var state = new TaskState(); state.setTaskType(TaskTypes.EXECUTION_TOOL_CALL);
        when(snapshots.load("task")).thenReturn(state);
        new ExecutionToolApprovalListener(snapshots).onDecision(new ToolApprovalDecisionEvent(1L, "write", "task", "execution", "EXECUTED", true, "done"));
        verify(snapshots, never()).transitionFrom(any(), eq(TaskStatus.RESUMED), eq(TaskStatus.DONE), any(), any());
    }
}
