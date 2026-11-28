package com.personaos.memory;

import com.personaos.memory.longterm.service.MemorySimilarityCalculator;
import com.personaos.runtime.TaskTypes;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 程序记忆服务。
 *
 * <p>程序记忆用于沉淀“复杂任务的执行经验”：当某类任务多次走过相同执行路径时，系统会记录 该路径的成功情况、平均耗时、平均 token 消耗和置信度。后续同类任务可以通过 {@link
 * #findBestPath(String)} 找到历史上置信度最高的成功路径，作为认知阶段或长任务引擎的 执行建议。
 *
 * <p>CognitionEngine 仍只提供建议；生产经验由 ExecutionLearningService 从计划终态采集，并由 DagPlanEngine 受控采用。
 * 本类保留旧查询接口；v2 采集以持久 outbox 和审核字段为准。
 *
 * <p>边界说明：短对话类任务和主人命令不进入程序记忆；程序记忆也不会直接执行路径，只返回历史建议。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProceduralMemoryService {

  private final ProceduralMemoryMapper mapper;
  private final MemorySimilarityCalculator similarityCalculator;

  /**
   * 候选路径按 goalSummary 相似度重排时的扫描上限。
   *
   * <p>只在同一 taskType 下取置信度最高的前若干条成功路径参与相似度比较，避免大表全扫。
   */
  static final int GOAL_MATCH_CANDIDATES = 20;

  /**
   * 认定"目标足够相似"的最小相似度阈值。
   *
   * <p>低于该阈值的候选不参与排序；没有相关路径时返回空，由规划方采用静态模板。
   */
  static final double GOAL_MATCH_MIN_SIMILARITY = 0.5;

  /**
   * 综合打分里目标相似度的权重（其余分配给历史置信度）。
   *
   * <p>综合分 = 相似度 × 权重 + 置信度 ×（1 − 权重）。以相似度为主、置信度为辅： 既优先选“最像这次任务目标”的路径，又在相似度接近时用历史可靠度打破平手。
   */
  static final double GOAL_SIMILARITY_WEIGHT = 0.7;

  /**
   * 进入程序记忆的最小步骤数。
   *
   * <p>少于该步骤数的任务通常是短链路操作，记录价值低，反而会污染复杂任务经验库。
   */
  static final int MIN_STEPS_TO_TRACK = 3;

  /**
   * 不写入也不查询程序记忆的任务类型。
   *
   * <p>{@code SOCIAL_REPLY} 和 {@code OWNER_COMMAND} 属于高频短任务，应该由规则、审批和长期记忆处理， 不应该把每次聊天回复都沉淀成可复用流程。
   */
  private static final Set<String> EXCLUDED_TASK_TYPES =
      Set.of(TaskTypes.SOCIAL_REPLY, TaskTypes.OWNER_COMMAND);

  /**
   * 记录一次复杂任务执行经验。
   *
   * <p>如果 {@code taskType + executionPath} 已存在，则更新该路径的置信度和平均成本；
   * 如果不存在，则插入一条新的程序记忆。该方法会跳过排除任务类型、步骤数不足的任务、 以及没有执行路径的任务。
   *
   * @param taskType 任务类型，例如复杂内容生产、数据分析或多步执行任务
   * @param taskGoalSummary 任务目标摘要，用于人类理解和后续相似度匹配
   * @param executionPath 执行路径，当前以字符串形式保存，通常是 JSON 数组或路径描述
   * @param stepCount 执行步骤数，少于 {@link #MIN_STEPS_TO_TRACK} 会被跳过
   * @param success 本次执行是否成功
   * @param durationMs 本次执行耗时，单位毫秒
   * @param tokenUsed 本次执行消耗的 token 数
   */
  public void record(
      String taskType,
      String taskGoalSummary,
      String executionPath,
      int stepCount,
      boolean success,
      long durationMs,
      int tokenUsed) {

    if (EXCLUDED_TASK_TYPES.contains(taskType)) {
      log.debug("[程序记忆] 跳过，排除类型不记录 | taskType:{}", taskType);
      return;
    }
    if (stepCount < MIN_STEPS_TO_TRACK) {
      log.debug("[程序记忆] 跳过，步骤数不足 | 步骤:{}", stepCount);
      return;
    }
    if (executionPath == null || executionPath.isBlank()) {
      return;
    }

    ProceduralMemory existing = mapper.findByTaskTypeAndExecutionPath(taskType, executionPath);

    if (existing != null) {
      updateConfidence(existing, success, durationMs, tokenUsed);
    } else {
      insertNew(
          taskType, taskGoalSummary, executionPath, stepCount, success, durationMs, tokenUsed);
    }
  }

  /**
   * 查找某类任务可复用的最佳成功路径。
   *
   * <p>当前查询策略只按 {@code taskType} 过滤，并选择置信度最高的成功路径。 需要目标相关性时使用带目标摘要的重载；该方法仅提供同类型历史建议。
   *
   * @param taskType 任务类型
   * @return 历史上置信度最高的成功执行路径；如果任务类型被排除或没有成功经验，则返回 {@code null}
   */
  public String findBestPath(String taskType) {
    if (EXCLUDED_TASK_TYPES.contains(taskType)) {
      return null;
    }

    ProceduralMemory best = mapper.findTopSuccessPathByTaskType(taskType);

    if (best == null) {
      log.debug("[程序记忆] 无历史经验 | taskType:{}", taskType);
      return null;
    }

    log.info(
        "[程序记忆] 复用成功路径 | taskType:{} 置信度:{} 耗时:{}ms",
        taskType,
        best.getConfidenceScore(),
        best.getDurationMs());
    return best.getExecutionPath();
  }

  /**
   * 查找某类任务下与给定目标最匹配的可复用成功路径。
   *
   * <p>在只按 {@code taskType} 精确匹配的基础上，进一步用 {@code taskGoalSummary} 的文本相似度重排： 同一 {@code taskType}
   * 下可能沉淀了多条目标不同的成功路径（例如同为内容生产，但一条是美妆脚本、 一条是数码测评），只按置信度选 top-1 可能复用到目标不相关的路径。这里取同类型的若干条高置信度成功路径， 按
   * {@code goalSummary} 与候选 {@code taskGoalSummary} 的相似度 × 置信度综合打分，选最相关的一条。
   *
   * <p>相似度复用 {@link MemorySimilarityCalculator}：本机默认走文本 bi-gram（对中文短句稳定、无需分词），
   * 配了真实向量时自动升级为语义相似。目标为空时返回空，由规划方使用静态模板。
   *
   * <p>v2 生产计划使用 ExecutionLearningService 的同域已确认路径查询；此兼容重载本身不授予执行权限。目标缺失或候选均低于阈值时返回空，
   * 不能用高置信度替代目标相关性。此方法只返回建议，不授予执行权限。
   *
   * @param taskType 任务类型
   * @param goalSummary 当前任务的目标摘要；为空时不选择经验路径
   * @return 最匹配的成功执行路径；类型被排除、目标缺失或无相关成功经验时返回 {@code null}
   */
  public String findBestPath(String taskType, String goalSummary) {
    if (EXCLUDED_TASK_TYPES.contains(taskType)) {
      return null;
    }
    if (!StringUtils.hasText(goalSummary)) {
      // No goal means no relevance evidence. Let the caller use its static plan.
      return null;
    }

    List<ProceduralMemory> candidates =
        mapper.findSuccessPathsByTaskType(taskType, GOAL_MATCH_CANDIDATES);
    if (candidates == null || candidates.isEmpty()) {
      log.debug("[程序记忆] 无历史经验 | taskType:{}", taskType);
      return null;
    }

    ProceduralMemory best = null;
    double bestScore = -1.0;
    double bestSimilarity = 0.0;
    for (ProceduralMemory candidate : candidates) {
      double similarity =
          similarityCalculator.similarity(goalSummary, candidate.getTaskGoalSummary());
      // Filter before ranking: high confidence must not rescue an unrelated path.
      if (!Double.isFinite(similarity) || similarity < GOAL_MATCH_MIN_SIMILARITY) continue;
      double confidence =
          candidate.getConfidenceScore() == null ? 0.0 : candidate.getConfidenceScore();
      // 综合打分：目标相似度为主、置信度为辅，兼顾“最像这次任务”和“历史最可靠”。
      double score =
          similarity * GOAL_SIMILARITY_WEIGHT + confidence * (1.0 - GOAL_SIMILARITY_WEIGHT);
      if (score > bestScore) {
        bestScore = score;
        bestSimilarity = similarity;
        best = candidate;
      }
    }

    if (best == null) return null;

    log.info(
        "[程序记忆] 目标相似度重排选中路径 | taskType:{} 综合分:{} 相似度:{} 置信度:{}",
        taskType,
        String.format("%.3f", bestScore),
        String.format("%.3f", bestSimilarity),
        best.getConfidenceScore());
    return best.getExecutionPath();
  }

  /**
   * 输出复杂任务成功率统计日志。
   *
   * <p>该方法主要用于人工巡检或夜间复盘日志，不返回数据给 API。统计维度来自 {@link
   * ProceduralMemoryMapper#getSuccessStatsByTaskType()}，会排除短对话类任务。
   */
  public void printComplexTaskStats() {
    List<Map<String, Object>> stats = mapper.getSuccessStatsByTaskType();
    if (stats == null || stats.isEmpty()) {
      log.info("[程序记忆] 暂无复杂任务记录");
      return;
    }
    log.info("[程序记忆] 复杂任务成功率统计：");
    for (Map<String, Object> row : stats) {
      String type = (String) row.get("taskType");
      long total = ((Number) row.get("total")).longValue();
      long successes = ((Number) row.get("successCount")).longValue();
      double rate = total > 0 ? (double) successes / total * 100 : 0;
      log.info("  {} → 成功 {}/{} ({:.1f}%)", type, successes, total, rate);
    }
  }

  /**
   * 更新已有执行路径的置信度和平均成本。
   *
   * <p>复杂点在两处：
   *
   * <ul>
   *   <li>置信度：成功增加 {@code 0.05}，失败减少 {@code 0.10}，并限制在 {@code 0.0..1.0}。
   *   <li>成本平滑：耗时和 token 使用指数移动平均，历史值占 {@code 70%}，新样本占 {@code 30%}。
   * </ul>
   *
   * <p>这样做可以让偶发失败更快降低路径可信度，同时避免一次网络抖动把长期平均耗时拉偏。
   *
   * @param memory 已存在的程序记忆记录
   * @param success 本次执行是否成功
   * @param durationMs 本次执行耗时，单位毫秒
   * @param tokenUsed 本次执行消耗的 token 数
   */
  private void updateConfidence(
      ProceduralMemory memory, boolean success, long durationMs, int tokenUsed) {
    double delta = success ? +0.05 : -0.10;
    double newScore = Math.max(0.0, Math.min(1.0, memory.getConfidenceScore() + delta));

    memory.setConfidenceScore(newScore);
    memory.setSuccess(success);

    // 【修正】使用指数移动平均(EMA)，防止偶尔的网络抖动毁掉历史数据
    // 历史数据占 70% 权重，新数据占 30% 权重
    long smoothDuration = (long) (memory.getDurationMs() * 0.7 + durationMs * 0.3);
    int smoothToken = (int) (memory.getTokenUsed() * 0.7 + tokenUsed * 0.3);

    memory.setDurationMs(smoothDuration);
    memory.setTokenUsed(smoothToken);

    mapper.updateById(memory);

    log.debug(
        "[程序记忆] 置信度更新 | 路径:{} {}→{:.2f}",
        memory.getExecutionPath(),
        success ? "+0.05" : "-0.10",
        newScore);
  }

  /**
   * 插入一条新的程序记忆。
   *
   * <p>首次成功路径的初始置信度是 {@code 0.55}，首次失败路径是 {@code 0.45}。 这样可以保留失败经验，但不会让失败路径在 {@link
   * #findBestPath(String)} 中被选为推荐路径。
   *
   * @param taskType 任务类型
   * @param taskGoalSummary 任务目标摘要
   * @param executionPath 执行路径
   * @param stepCount 执行步骤数
   * @param success 本次执行是否成功
   * @param durationMs 本次执行耗时，单位毫秒
   * @param tokenUsed 本次执行消耗的 token 数
   */
  private void insertNew(
      String taskType,
      String taskGoalSummary,
      String executionPath,
      int stepCount,
      boolean success,
      long durationMs,
      int tokenUsed) {
    double initScore = success ? 0.55 : 0.45;
    ProceduralMemory memory =
        ProceduralMemory.builder()
            .taskType(taskType)
            .taskGoalSummary(taskGoalSummary)
            .executionPath(executionPath)
            .stepCount(stepCount)
            .success(success)
            .confidenceScore(initScore)
            .durationMs(durationMs)
            .tokenUsed(tokenUsed)
            .build(); // createdAt 由 MyBatis-Plus 自动填充

    mapper.insert(memory);
    log.info("[程序记忆] 新增执行经验 | taskType:{} 步骤:{} 结果:{}", taskType, stepCount, success ? "成功" : "失败");
  }
}
