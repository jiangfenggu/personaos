package com.personaos.memory;

import com.personaos.memory.longterm.service.MemorySimilarityCalculator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ProceduralMemoryService} 单元测试，重点验证按 goalSummary 的相似度重排。
 */
class ProceduralMemoryServiceTest {

    private final ProceduralMemoryMapper mapper = mock(ProceduralMemoryMapper.class);
    private final MemorySimilarityCalculator similarityCalculator = mock(MemorySimilarityCalculator.class);
    private final ProceduralMemoryService service = new ProceduralMemoryService(mapper, similarityCalculator);

    @Test
    void goalRerankPicksMostSimilarPathOverHigherConfidence() {
        ProceduralMemory beauty = ProceduralMemory.builder()
                .taskType("CONTENT_PRODUCTION").taskGoalSummary("美妆短视频脚本")
                .executionPath("[\"beauty\"]").success(true).confidenceScore(0.8).build();
        ProceduralMemory tech = ProceduralMemory.builder()
                .taskType("CONTENT_PRODUCTION").taskGoalSummary("数码测评脚本")
                .executionPath("[\"tech\"]").success(true).confidenceScore(0.85).build();
        when(mapper.findSuccessPathsByTaskType(eq("CONTENT_PRODUCTION"), anyInt()))
                .thenReturn(List.of(tech, beauty));
        // 目标是美妆：与美妆路径高相似、与数码低相似。即便数码置信度更高，也应选美妆。
        when(similarityCalculator.similarity(eq("美妆短视频脚本"), eq("美妆短视频脚本"))).thenReturn(0.95);
        when(similarityCalculator.similarity(eq("美妆短视频脚本"), eq("数码测评脚本"))).thenReturn(0.1);

        String path = service.findBestPath("CONTENT_PRODUCTION", "美妆短视频脚本");

        assertEquals("[\"beauty\"]", path);
    }

    @Test
    void goalRerankReturnsNoPathWhenAllDissimilar() {
        ProceduralMemory a = ProceduralMemory.builder()
                .taskType("CONTENT_PRODUCTION").taskGoalSummary("美妆脚本")
                .executionPath("[\"a\"]").success(true).confidenceScore(0.9).build();
        ProceduralMemory b = ProceduralMemory.builder()
                .taskType("CONTENT_PRODUCTION").taskGoalSummary("数码脚本")
                .executionPath("[\"b\"]").success(true).confidenceScore(0.7).build();
        // 没有目标相关路径时让规划方回退静态模板。
        when(mapper.findSuccessPathsByTaskType(eq("CONTENT_PRODUCTION"), anyInt()))
                .thenReturn(List.of(a, b));
        when(similarityCalculator.similarity(any(), any())).thenReturn(0.1);

        String path = service.findBestPath("CONTENT_PRODUCTION", "旅游攻略");

        assertNull(path);
    }

    @Test
    void goalRerankReturnsNullWhenNoSuccessPaths() {
        when(mapper.findSuccessPathsByTaskType(any(), anyInt())).thenReturn(List.of());

        String path = service.findBestPath("CONTENT_PRODUCTION", "任意目标");

        assertNull(path);
    }

    @Test
    void emptyGoalDoesNotSelectAnUnrelatedPath() {
        ProceduralMemory top = ProceduralMemory.builder()
                .taskType("CONTENT_PRODUCTION").taskGoalSummary("任意")
                .executionPath("[\"top\"]").success(true).confidenceScore(0.9).build();
        when(mapper.findTopSuccessPathByTaskType("CONTENT_PRODUCTION")).thenReturn(top);

        String path = service.findBestPath("CONTENT_PRODUCTION", "");

        assertNull(path);
    }

    @Test
    void lowSimilarityCandidateCannotOutrankARelevantCandidate() {
        var irrelevant = ProceduralMemory.builder().taskGoalSummary("unrelated").executionPath("wrong").confidenceScore(1.0).build();
        var relevant = ProceduralMemory.builder().taskGoalSummary("related").executionPath("right").confidenceScore(0.5).build();
        when(mapper.findSuccessPathsByTaskType(eq("CONTENT_PRODUCTION"), anyInt())).thenReturn(List.of(irrelevant, relevant));
        when(similarityCalculator.similarity("goal", "unrelated")).thenReturn(0.49);
        when(similarityCalculator.similarity("goal", "related")).thenReturn(0.51);
        assertEquals("right", service.findBestPath("CONTENT_PRODUCTION", "goal"));
    }

    @Test
    void invalidSimilarityNeverSelectsAPath() {
        var invalid = ProceduralMemory.builder().taskGoalSummary("invalid").executionPath("wrong").confidenceScore(1.0).build();
        when(mapper.findSuccessPathsByTaskType(eq("CONTENT_PRODUCTION"), anyInt())).thenReturn(List.of(invalid));
        when(similarityCalculator.similarity("goal", "invalid")).thenReturn(Double.NaN);
        assertNull(service.findBestPath("CONTENT_PRODUCTION", "goal"));
    }
}
