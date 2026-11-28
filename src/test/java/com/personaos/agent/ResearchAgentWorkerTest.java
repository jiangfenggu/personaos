package com.personaos.agent;

import com.personaos.research.DailyReviewService;
import com.personaos.research.ResearchReport;
import com.personaos.runtime.TaskStatus;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.RiskLevel;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResearchAgentWorkerTest {

    private final DailyReviewService dailyReviewService = mock(DailyReviewService.class);
    private final ResearchAgentWorker worker = new ResearchAgentWorker(dailyReviewService);

    @Test
    void descriptorIsReadOnlyAndNeedsNoApproval() {
        AgentDescriptor descriptor = worker.descriptor();
        assertTrue(descriptor.supports(TaskTypes.RESEARCH_DAILY_REVIEW));
        assertEquals(RiskLevel.L1_READ_PRIVATE, descriptor.defaultRisk());
        assertFalse(descriptor.requiresApprovalByDefault());
        assertEquals("research", descriptor.lane());
    }

    @Test
    void runGeneratesReportAndReturnsDone() throws Exception {
        when(dailyReviewService.generate(any(), any())).thenReturn(ResearchReport.builder()
                .id(1L)
                .reportDate(LocalDate.now())
                .windowFrom(LocalDateTime.now().minusHours(24))
                .windowTo(LocalDateTime.now())
                .summary("ok")
                .build());

        AgentRunResult result = worker.run(
                new TaskRunContext("t1", TaskTypes.RESEARCH_DAILY_REVIEW, "{}", 0));

        assertEquals(TaskStatus.DONE, result.status());
        verify(dailyReviewService).generate(any(), any());
    }
}
