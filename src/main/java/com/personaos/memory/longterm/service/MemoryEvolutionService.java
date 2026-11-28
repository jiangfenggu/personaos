package com.personaos.memory.longterm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.config.MemoryProperties;
import com.personaos.memory.longterm.mapper.MemoryEvolutionLogMapper;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.model.MemoryEvolutionLog;
import com.personaos.memory.longterm.model.MemoryItem;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 长期记忆进化引擎（系统说明模块 8 的"夜间进化"）。
 *
 * <p>确定性、默认零 LLM、保守可恢复。由 {@link #evolve()} 顺序编排四个可独立开关的子步骤：</p>
 * <ol>
 *   <li><b>精确去重</b> {@link #mergeDuplicates()}：同一主体下内容<em>完全相同</em>的活跃事实，
 *       保留置信度最高一条，其余标 {@code SUPERSEDED}。</li>
 *   <li><b>相似合并</b> {@link #mergeSimilar()}：同一分组内相似度达阈值的事实合并。相似度默认走
 *       文本降级（bi-gram Jaccard），可选向量。见 {@link MemorySimilarityCalculator}。</li>
 *   <li><b>遗忘低价值</b> {@link #forgetStale()}：综合重要性、置信度、访问衰减、关联度算出保留分，
 *       低于阈值且足够旧的活跃记忆标 {@code EXPIRED}。</li>
 *   <li><b>假设规则</b> {@link #proposeRules()}：从高稳定度事实提炼候选规则，写入待确认，不自动生效。</li>
 * </ol>
 *
 * <p>所有合并/遗忘都是软删除（行仍在、可人工恢复），召回按 {@code status=ACTIVE} 过滤，因此自动退出召回。
 * 每个进化判断都会写一条 {@link MemoryEvolutionLog}，事后可回答"为什么这条被合并/遗忘"。
 * 单个子步骤抛异常只记日志并把该步计数记为 0，不影响其余步骤（失败隔离）。</p>
 */
@Slf4j
@Service
public class MemoryEvolutionService {

    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final int MAX_SCAN = 2000;

    private final MemoryItemMapper memoryItemMapper;
    private final MemoryProperties memoryProperties;
    private final MemoryEvolutionStore evolutionStore;
    private final MemoryEvolutionLogMapper memoryEvolutionLogMapper;
    private final MemorySimilarityCalculator similarityCalculator;
    private final HypothesisRuleService hypothesisRuleService;
    /**
     * 构造记忆演化服务。
     */

    public MemoryEvolutionService(MemoryItemMapper memoryItemMapper,
                                  MemoryProperties memoryProperties,
                                  MemoryEvolutionLogMapper memoryEvolutionLogMapper,
                                  MemorySimilarityCalculator similarityCalculator,
                                  HypothesisRuleService hypothesisRuleService,
                                  MemoryEvolutionStore evolutionStore) {
        this.memoryItemMapper = memoryItemMapper;
        this.memoryProperties = memoryProperties;
        this.evolutionStore = evolutionStore;
        this.memoryEvolutionLogMapper = memoryEvolutionLogMapper;
        this.similarityCalculator = similarityCalculator;
        this.hypothesisRuleService = hypothesisRuleService;
    }

    /**
     * 进化结果。
     *
     * @param exactMerged 精确去重合并（SUPERSEDED）的记忆数
     * @param similarMerged 相似合并（SUPERSEDED）的记忆数
     * @param forgotten 被遗忘（EXPIRED）的记忆数
     * @param proposedRules 新生成的假设规则候选数
     */
    public record EvolutionResult(int exactMerged, int similarMerged, int forgotten, int proposedRules) {
    }

    /**
     * 运行一轮进化：精确去重 → 相似合并 → 遗忘 → 假设规则。
     *
     * <p>每步按配置独立开关，且各自失败隔离，保证一步出错不拖垮整轮夜间任务。</p>
     */
    public EvolutionResult evolve() {
        MemoryProperties.Evolution config = memoryProperties.getEvolution();
        int exactMerged = config.isMergeExact() ? safely("merge-exact", this::mergeDuplicates) : 0;
        int similarMerged = config.getMergeSimilar().isEnabled() ? safely("merge-similar", this::mergeSimilar) : 0;
        int forgotten = config.getForget().isEnabled() ? safely("forget", this::forgetStale) : 0;
        int proposedRules = config.getProposeRules().isEnabled() ? safely("propose-rules", this::proposeRules) : 0;
        log.info("[memory-evolution] exactMerged={} similarMerged={} forgotten={} proposedRules={}",
                exactMerged, similarMerged, forgotten, proposedRules);
        return new EvolutionResult(exactMerged, similarMerged, forgotten, proposedRules);
    }

    /**
     * 合并同一主体下内容重复的活跃事实，保留置信度最高的一条。
     *
     * @return 被标记 SUPERSEDED 的记忆数
     */
    int mergeDuplicates() {
        List<MemoryItem> active = loadActive();

        Map<String, List<MemoryItem>> groups = new LinkedHashMap<>();
        for (MemoryItem item : active) {
            groups.computeIfAbsent(dedupeKey(item), key -> new ArrayList<>()).add(item);
        }

        int merged = 0;
        for (List<MemoryItem> group : groups.values()) {
            if (group.size() <= 1) {
                continue;
            }
            merged += mergeGroup(group, "MERGE_EXACT", 1.0);
        }
        return merged;
    }

    /**
     * 相似合并：在同一 (owner, subjectType, subjectId, memoryType) 分组内，把相似度达到阈值的活跃事实
     * 合并到组内置信度最高的一条上。分组保证绝不跨主体、跨记忆类型合并。
     *
     * @return 被标记 SUPERSEDED 的记忆数
     */
    int mergeSimilar() {
        MemoryProperties.MergeSimilar config = memoryProperties.getEvolution().getMergeSimilar();
        List<MemoryItem> active = loadActive();

        Map<String, List<MemoryItem>> groups = new LinkedHashMap<>();
        for (MemoryItem item : active) {
            groups.computeIfAbsent(subjectKey(item), key -> new ArrayList<>()).add(item);
        }

        int merged = 0;
        int maxCompare = Math.max(2, config.getMaxComparePerGroup());
        for (List<MemoryItem> group : groups.values()) {
            if (group.size() <= 1) {
                continue;
            }
            List<MemoryItem> scope = group.size() > maxCompare ? group.subList(0, maxCompare) : group;
            merged += mergeSimilarWithinGroup(scope, config.getThreshold());
        }
        return merged;
    }

    /**
     * 组内两两比较，把与"保留候选"相似度达阈值的记忆聚成一簇后合并。
     *
     * <p>贪心策略：按置信度降序遍历，未被吸收的记忆成为簇心，后续与其相似的记忆归入该簇。
     * 这样置信度最高的记忆天然成为保留条，符合合并保留策略。</p>
     */
    private int mergeSimilarWithinGroup(List<MemoryItem> group, double threshold) {
        List<MemoryItem> ordered = new ArrayList<>(group);
        ordered.sort(Comparator
                .comparingDouble((MemoryItem item) -> -score(item.getConfidenceScore()))
                .thenComparingInt(item -> -sourceCount(item))
                .thenComparing(item -> item.getId() == null ? Long.MAX_VALUE : item.getId()));

        boolean[] absorbed = new boolean[ordered.size()];
        int merged = 0;
        for (int i = 0; i < ordered.size(); i++) {
            if (absorbed[i]) {
                continue;
            }
            MemoryItem keep = ordered.get(i);
            List<MemoryItem> cluster = new ArrayList<>();
            cluster.add(keep);
            for (int j = i + 1; j < ordered.size(); j++) {
                if (absorbed[j]) {
                    continue;
                }
                MemoryItem candidate = ordered.get(j);
                // 内容完全相同的已由精确去重处理，这里只关注"相似但不相同"，避免重复计费/重复日志。
                if (isExactSame(keep, candidate)) {
                    continue;
                }
                double similarity = similarityCalculator.similarity(keep.getContent(), candidate.getContent());
                if (similarity >= threshold) {
                    absorbed[j] = true;
                    cluster.add(candidate);
                }
            }
            if (cluster.size() > 1) {
                merged += mergeGroup(cluster, "MERGE_SIMILAR", threshold);
            }
        }
        return merged;
    }

    /** Similarity has finished; failures are isolated only after the cluster transaction rolls back. */
    private int mergeGroup(List<MemoryItem> cluster, String action, double similarity) {
        try { return evolutionStore.merge(cluster, action, similarity, similarityCalculator.strategy()); }
        catch (Exception e) { log.error("[memory-evolution] cluster rolled back action={}", action, e); return 0; }
    }

    /**
     * 遗忘低价值记忆：综合重要性、置信度、访问衰减、关联度算出保留分，低于阈值且足够旧的活跃记忆标 EXPIRED。
     *
     * <p>相比旧版"仅低重要性 + 旧"，这里补上"低访问、低关联"两个维度，符合系统说明"遗忘低访问低关联记忆"。
     * 一条被频繁召回或证据充足的记忆，即便重要性打分偏低也会被保留。</p>
     *
     * @return 被遗忘的记忆数
     */
    int forgetStale() {
        MemoryProperties.Forget config = memoryProperties.getEvolution().getForget();
        var candidates = memoryItemMapper.selectList(new LambdaQueryWrapper<MemoryItem>()
                .eq(MemoryItem::getStatus, STATUS_ACTIVE)
                .lt(MemoryItem::getCreatedAt, LocalDateTime.now().minusDays(Math.max(1, config.getMinAgeDays())))
                .last("LIMIT " + MAX_SCAN));
        int forgotten = 0;
        for (MemoryItem item : candidates) {
            try { if (evolutionStore.forget(item, config)) forgotten++; }
            catch (Exception e) { log.error("[memory-evolution] forgetting rolled back id={}", item.getId(), e); }
        }
        return forgotten;
    }

    /**
     * 假设规则生成：委托 {@link HypothesisRuleService} 从高稳定度事实和高成功率执行路径提炼候选规则，
     * 写入待确认，绝不自动生效。
     *
     * @return 新生成的候选规则数
     */
    int proposeRules() {
        MemoryProperties.ProposeRules config = memoryProperties.getEvolution().getProposeRules();
        List<HypothesisRuleService.Proposal> proposals = hypothesisRuleService.proposeFromMemory(
                config.getMinConfidence(), config.getMinSourceCount(), MAX_SCAN);
        for (HypothesisRuleService.Proposal proposal : proposals) {
            recordLog("PROPOSE_RULE", proposal.evidenceMemoryId(), Map.of(
                    "ruleType", proposal.ruleType(),
                    "hypothesisRuleId", proposal.hypothesisRuleId()
            ));
        }
        return proposals.size();
    }

    /**
     * 加载活跃记忆，按合并保留优先级预排序。
     */
    private List<MemoryItem> loadActive() {
        return memoryItemMapper.selectList(new LambdaQueryWrapper<MemoryItem>()
                .eq(MemoryItem::getStatus, STATUS_ACTIVE)
                .orderByDesc(MemoryItem::getConfidenceScore)
                .orderByDesc(MemoryItem::getSourceCount)
                .orderByAsc(MemoryItem::getId)
                .last("LIMIT " + MAX_SCAN));
    }

    /**
     * 执行一个进化子步骤并隔离其失败。
     */
    private int safely(String step, java.util.function.IntSupplier action) {
        try {
            return action.getAsInt();
        } catch (Exception e) {
            log.error("[memory-evolution] step {} failed", step, e);
            return 0;
        }
    }
    /**
     * 记录审计或状态（Log）。
     *
     * @param action 参数
     * @param memoryId 参数
     * @param detail 参数
     */

    private void recordLog(String action, Long memoryId, Map<String, Object> detail) {
        try {
            memoryEvolutionLogMapper.insert(MemoryEvolutionLog.builder()
                    .action(action)
                    .memoryId(memoryId)
                    .detailJson(new LinkedHashMap<>(detail))
                    .createdAt(LocalDateTime.now())
                    .build());
        } catch (Exception e) {
            log.warn("[memory-evolution] write evolution log failed action={} memoryId={}", action, memoryId, e);
        }
    }
    /**
     * 判断条件（ExactSame）。
     *
     * @param a 参数
     * @param b 参数
     * @return 返回值
     */

    private boolean isExactSame(MemoryItem a, MemoryItem b) {
        return dedupeKey(a).equals(dedupeKey(b));
    }
    /**
     * 执行内部方法 dedupeKey。
     *
     * @param item 参数
     * @return 返回值
     */

    private String dedupeKey(MemoryItem item) {
        return subjectKey(item) + "|" + nullSafe(item.getContent());
    }
    /**
     * 执行内部方法 subjectKey。
     *
     * @param item 参数
     * @return 返回值
     */

    private String subjectKey(MemoryItem item) {
        return item.getOwnerId()
                + "|" + item.getSubjectType()
                + "|" + item.getSubjectId()
                + "|" + nullSafe(item.getMemoryType())
                + "|" + nullSafe(item.getScopeType()) + "|" + nullSafe(item.getScopeId());
    }

    /**
     * 计算合并保留项排序分数。
     *
     * @param value 记忆分数，可为空
     * @return 空值按 0 处理，避免排序时出现空指针
     */
    private double score(Double value) {
        return value == null ? 0.0 : value;
    }
    /**
     * 执行内部方法 sourceCount。
     *
     * @param item 参数
     * @return 返回值
     */

    private int sourceCount(MemoryItem item) {
        return item.getSourceCount() == null ? 0 : item.getSourceCount();
    }
    /**
     * 执行内部方法 nullSafe。
     *
     * @param value 参数
     * @return 返回值
     */

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }
}
