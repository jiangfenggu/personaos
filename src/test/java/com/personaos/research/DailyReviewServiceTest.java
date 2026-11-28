package com.personaos.research;

import com.personaos.approval.model.DraftMessage;
import com.personaos.dream.DreamInput;
import com.personaos.dream.DreamInputCollector;
import com.personaos.runtime.TaskRun;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DailyReviewServiceTest {

    private final DreamInputCollector collector = mock(DreamInputCollector.class);
    private final ResearchReportMapper reportMapper = mock(ResearchReportMapper.class);
    private final DailyReviewService service = new DailyReviewService(collector, reportMapper, List.of());

    @Test
    void generateCountsFactsAndPersistsReport() {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = to.minusHours(24);
        DreamInput input = new DreamInput(
                from, to,
                List.of(mock(TaskRun.class), mock(TaskRun.class)), // 2 failed runs
                List.of(),                                         // 0 successful runs
                List.of(mock(DraftMessage.class)),                 // 1 pending draft
                List.of(),                                         // 0 rejected
                List.of(),                                         // 0 gateway failures
                List.of());                                        // 0 recall logs
        when(collector.collect(from, to)).thenReturn(input);

        ResearchReport report = service.generate(from, to);

        assertEquals(2, report.getFailedTaskCount());
        assertEquals(1, report.getPendingDraftCount());
        assertEquals(0, report.getRejectedDraftCount());
        assertEquals(from.toLocalDate(), report.getReportDate());
        assertNotNull(report.getSummary());
        assertTrue(report.getSummary().contains("失败任务：2"));
        verify(reportMapper).insert(any(ResearchReport.class));
    }

    @Test
    void quietDayProducesStableVerdict() {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = to.minusHours(24);
        DreamInput input = new DreamInput(from, to,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        when(collector.collect(from, to)).thenReturn(input);

        ResearchReport report = service.generate(from, to);

        assertEquals(0, report.getFailedTaskCount());
        assertTrue(report.getSummary().contains("运行平稳"));
    }

    @Test
    void externalResearchItemsAreAppendedToSummary() {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = to.minusHours(24);
        DreamInput input = new DreamInput(from, to,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        when(collector.collect(from, to)).thenReturn(input);
        ResearchSource source = new FixedResearchSource(List.of(
                new ResearchItem("rss", "AI 新闻", "https://example.com/a", "摘要", to.minusHours(1))
        ));
        DailyReviewService serviceWithSource = new DailyReviewService(collector, reportMapper, List.of(source));

        ResearchReport report = serviceWithSource.generate(from, to);

        assertTrue(report.getSummary().contains("## 外部信息"));
        assertTrue(report.getSummary().contains("AI 新闻"));
        assertTrue(report.getSummary().contains("https://example.com/a"));
    }

    @Test
    void failingExternalSourceDoesNotBlockReport() {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = to.minusHours(24);
        DreamInput input = new DreamInput(from, to,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        when(collector.collect(from, to)).thenReturn(input);
        ResearchSource brokenSource = new BrokenResearchSource();
        DailyReviewService serviceWithSource = new DailyReviewService(collector, reportMapper, List.of(brokenSource));

        ResearchReport report = serviceWithSource.generate(from, to);

        assertTrue(report.getSummary().contains("运行平稳"));
    }

    private record FixedResearchSource(List<ResearchItem> items) implements ResearchSource {

        @Override
        public String sourceName() {
            return "fixed";
        }

        @Override
        public List<ResearchItem> collect(LocalDateTime from, LocalDateTime to) {
            return items;
        }
    }

    private static class BrokenResearchSource implements ResearchSource {

        @Override
        public String sourceName() {
            return "broken";
        }

        @Override
        public List<ResearchItem> collect(LocalDateTime from, LocalDateTime to) {
            throw new RuntimeException("source down");
        }
    }
}
