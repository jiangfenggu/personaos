package com.personaos.research;

import com.personaos.runtime.TaskQueue;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** The daily business window supplies a stable key across duplicate scheduler runs. */
class DailyResearchJobTest {
    @Test void repeatedWindowUsesTheSameKey() {
        var queue = mock(TaskQueue.class);
        var job = new DailyResearchJob(queue);
        job.scheduleDailyReview(); job.scheduleDailyReview();
        var keys = ArgumentCaptor.forClass(String.class);
        verify(queue, times(2)).submitSystemTask(eq("RESEARCH_DAILY_REVIEW"), eq("{}"), eq(5),
                eq("schedule:daily-research"), keys.capture());
        assertEquals(keys.getAllValues().get(0), keys.getAllValues().get(1));
        assertDoesNotThrow(() -> java.time.LocalDate.parse(keys.getValue()));
    }
}
