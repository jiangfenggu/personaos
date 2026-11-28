package com.personaos.memory.longterm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.infra.JsonStringTypeHandler;
import com.personaos.memory.ProceduralMemory;
import com.personaos.memory.ProceduralMemoryMapper;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.model.HypothesisRule;
import com.personaos.memory.longterm.model.MemoryItem;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 假设规则"确认后生效"服务（补齐做梦/记忆进化共同的"最后一公里"）。
 *
 * <p>在此之前，候选规则被主人 {@code APPROVED} 之后只是状态变化，<b>不产生任何真实行为改变</b>——
 * 这是贯穿做梦、假设规则、价值评分三处的系统性缺口。本类负责把已确认的候选<b>真正提升到它的归宿</b>， 让确认动作产生可观察的效果。
 *
 * <p><b>为什么不是"注入 easy-rules 认知引擎"</b>：认知引擎的 easy-rules 规则是 APPROVE/REJECT/SUSPEND
 * 的决策门，而当前三类候选（采纳事实偏好、复用执行路径、做梦跟进）都不天然产生门决策。若强行塞进 easy-rules
 * 只会造出一根"空管道"，反而变成假实现。因此"生效"按候选类型分派到各自真正影响系统行为的位置：
 *
 * <ul>
 *   <li>{@code FACT_PATTERN} → 把来源记忆提升为主人确认事实（置信度拉满 + {@code ownerConfirmed} 标记）， 社交回复召回时会把它当作权威事实。
 *   <li>{@code PROCEDURAL_PATH} → 把对应任务类型的成功执行路径置信度提升到高位， 认知阶段三 {@code findBestPath} 会优先复用它。
 *   <li>{@code DREAM_INSIGHT} → 做梦跟进类候选没有通用执行器，只记录激活审计并推进状态，供后续人工或专项处理。
 * </ul>
 *
 * <p><b>安全边界</b>：只处理已 {@code APPROVED} 的候选（由主人确认过），激活是幂等的（重复激活不叠加），
 * 且激活只提升置信度/加确认标记，不新增外部动作、不绕过安全审批。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RuleActivationService {

  static final String RULE_TYPE_FACT = "FACT_PATTERN";
  static final String RULE_TYPE_PROCEDURAL = "PROCEDURAL_PATH";
  static final String RULE_TYPE_DREAM = "DREAM_INSIGHT";

  /** 确认事实的目标置信度：主人明确认可，视为权威事实。 */
  private static final double CONFIRMED_CONFIDENCE = 1.0;

  /** 确认执行路径的目标置信度：高于自动学习上限，确保被 findBestPath 优先选中。 */
  private static final double CONFIRMED_PATH_CONFIDENCE = 0.99;

  private final MemoryItemMapper memoryItemMapper;
  private final ProceduralMemoryMapper proceduralMemoryMapper;
  private final MemoryProfileProjector profileProjector;

  /**
   * 激活结果，用于回写候选的 activation_note 并向调用方说明"生效做了什么"。
   *
   * @param success 是否成功产生了真实生效动作
   * @param note 面向审计与展示的中文说明
   */
  public record ActivationResult(boolean success, String note) {}

  /**
   * 按候选类型把已确认的规则提升到其真正归宿。
   *
   * <p>调用方应保证传入的候选已是 {@code APPROVED}。该方法不改候选状态本身， 只执行"生效"动作并返回结果，状态推进由调用方（{@link
   * HypothesisRuleService}）负责。
   *
   * @param rule 已确认的候选规则
   * @return 激活结果
   */
  @org.springframework.transaction.annotation.Transactional(
      propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
  public ActivationResult activate(HypothesisRule rule) {
    if (rule == null) {
      return new ActivationResult(false, "候选为空，无法激活");
    }
    if (!"APPROVED".equals(rule.getStatus())) {
      return new ActivationResult(false, "候选尚未批准，不能生效");
    }
    String ruleType = rule.getRuleType();
    try {
      if (RULE_TYPE_FACT.equals(ruleType)) {
        return activateFact(rule);
      }
      if (RULE_TYPE_PROCEDURAL.equals(ruleType)) {
        return activateProcedural(rule);
      }
      if (RULE_TYPE_DREAM.equals(ruleType)) {
        return activateDream(rule);
      }
      return new ActivationResult(false, "未知候选类型，未执行生效动作：" + ruleType);
    } catch (org.springframework.dao.DataAccessException e) {
      // 数据库失败必须回滚整个审核；不可吞掉异常后留下部分生效或失效事务。
      throw e;
    } catch (Exception e) {
      // Unexpected failures after mutation must roll back confirmation and projection
      // together. Expected source mismatches return a failed result before any writes.
      throw new IllegalStateException("规则生效事务失败", e);
    }
  }

  /**
   * 生效事实模式候选：把来源记忆提升为主人确认事实。
   *
   * <p>置信度拉满到 {@link #CONFIRMED_CONFIDENCE}，并在 {@code attributes_json} 打上 {@code
   * ownerConfirmed=true} 标记。社交回复召回按置信度排序，因此确认后的事实会优先进入 prompt 上下文，成为回复时的权威依据。
   */
  private ActivationResult activateFact(HypothesisRule rule) {
    Long memoryId = parseFirstMemoryId(rule.getEvidenceMemoryIds());
    if (memoryId == null) {
      return new ActivationResult(false, "事实候选缺少来源记忆 ID，无法提升");
    }
    // All memory mutations take the subject lock before row locks; rule review already
    // holds its own rule row, and no memory mutation takes a rule row in reverse order.
    MemoryItem hint = memoryItemMapper.selectById(memoryId);
    if (hint == null) return new ActivationResult(false, "来源记忆不存在：" + memoryId);
    memoryItemMapper.lockSubject(hint.getOwnerId(), hint.getSubjectType(), hint.getSubjectId());
    // 与审核共用事务；锁定来源后核对快照，避免自动记忆更新偷换主人批准的事实。
    MemoryItem item =
        memoryItemMapper.selectOne(
            new LambdaQueryWrapper<MemoryItem>()
                .eq(MemoryItem::getId, memoryId)
                .last("FOR UPDATE"));
    if (item == null) {
      return new ActivationResult(false, "来源记忆不存在（可能已被合并或遗忘）：" + memoryId);
    }
    Map<String, Object> action = rule.getActionJson();
    if (!"ACTIVE".equals(item.getStatus())
        || !StringUtils.hasText(rule.getOwnerId())
        || !Objects.equals(rule.getOwnerId(), item.getOwnerId())
        || !Objects.equals(readCondition(rule, "subjectType"), item.getSubjectType())
        || !Objects.equals(readCondition(rule, "subjectId"), item.getSubjectId())
        || action == null
        || !"ADOPT_FACT".equals(action.get("kind"))
        || !(action.get("fact") instanceof String fact)
        || !StringUtils.hasText(fact)
        || !Objects.equals(fact, item.getContent())) {
      return new ActivationResult(false, "来源事实已改变、已失效或不属于此候选，未执行生效动作");
    }
    if (memoryItemMapper.confirmFact(memoryId, rule.getId(), CONFIRMED_CONFIDENCE) != 1) {
      throw new org.springframework.dao.DataIntegrityViolationException(
          "Source memory update did not affect one row");
    }
    profileProjector.refreshAfterMutation(item);
    return new ActivationResult(true, "已把来源记忆 " + memoryId + " 提升为主人确认事实（置信度拉满）");
  }

  /**
   * 生效执行路径候选：只提升主人看到并批准的来源路径。
   *
   * <p>新候选绑定来源 ID；历史候选按已保存的路径精确匹配。来源改变时保持未生效， 不能退回当前最佳路径，防止批准 A 实际提升 B。
   */
  private ActivationResult activateProcedural(HypothesisRule rule) {
    String taskType = readCondition(rule, "taskType");
    if (!StringUtils.hasText(taskType)) {
      return new ActivationResult(false, "执行路径候选缺少 taskType，无法提升");
    }
    Map<String, Object> action = rule.getActionJson();
    if (action == null
        || !"REUSE_PATH".equals(action.get("kind"))
        || !(action.get("executionPath") instanceof String approvedPath)
        || !StringUtils.hasText(approvedPath)) {
      return new ActivationResult(false, "执行路径候选缺少已批准的路径快照，无法提升");
    }
    Long sourceId = parseFirstMemoryId(String.valueOf(action.get("proceduralMemoryId")));
    if (action.containsKey("proceduralMemoryId") && sourceId == null) {
      return new ActivationResult(false, "执行路径来源 ID 无效，未执行生效动作");
    }
    LambdaQueryWrapper<ProceduralMemory> query =
        new LambdaQueryWrapper<ProceduralMemory>()
            .eq(ProceduralMemory::getTaskType, taskType)
            .eq(ProceduralMemory::getSuccess, true);
    if (sourceId != null) {
      query.eq(ProceduralMemory::getId, sourceId);
    } else {
      query
          .apply(
              "execution_path = CAST({0} AS jsonb)",
              JsonStringTypeHandler.databaseJson(approvedPath))
          .orderByAsc(ProceduralMemory::getId);
    }
    ProceduralMemory best = proceduralMemoryMapper.selectOne(query.last("LIMIT 1 FOR UPDATE"));
    if (best == null) {
      return new ActivationResult(false, "找不到已批准的成功路径，来源可能已变更");
    }
    if (!taskType.equals(best.getTaskType())
        || !Boolean.TRUE.equals(best.getSuccess())
        || !JsonStringTypeHandler.sameValue(approvedPath, best.getExecutionPath())) {
      return new ActivationResult(false, "来源执行路径已改变，未执行生效动作");
    }
    // 主人确认不能降低已经更高的置信度。
    best.setConfidenceScore(
        Math.max(
            CONFIRMED_PATH_CONFIDENCE,
            best.getConfidenceScore() == null ? 0.0 : best.getConfidenceScore()));
    if (Integer.valueOf(2).equals(best.getSchemaVersion())
        && Integer.valueOf(2).equals(best.getSemanticsVersion())
        && Boolean.TRUE.equals(best.getReusable())) {
      best.setConfirmed(true);
      best.setVersion(best.getVersion() == null ? 1 : best.getVersion() + 1);
    }
    if (proceduralMemoryMapper.updateById(best) != 1) {
      throw new org.springframework.dao.DataIntegrityViolationException(
          "Approved path update did not affect one row");
    }
    return new ActivationResult(
        true, "已把 taskType=" + taskType + " 的成功路径提升为确认路径（置信度 " + CONFIRMED_PATH_CONFIDENCE + "）");
  }

  /**
   * 生效做梦跟进候选：无通用执行器，只记录激活审计并推进状态。
   *
   * <p>做梦跟进动作（复查画像、检查网关等）种类多样且多需人工介入，不适合自动执行。 这里只把它标记为已激活，留痕供后续处理，避免假装做了自动化。
   */
  private ActivationResult activateDream(HypothesisRule rule) {
    String action = readCondition(rule, "action");
    log.info("[规则生效] 做梦跟进候选已确认并记录 ruleId={} action={}", rule.getId(), action);
    return new ActivationResult(
        true,
        "做梦跟进候选已确认并记录，等待人工或专项处理" + (StringUtils.hasText(action) ? "（动作：" + action + "）" : ""));
  }

  /** 从逗号分隔的证据记忆 ID 串里取第一个。 */
  private Long parseFirstMemoryId(String evidenceMemoryIds) {
    if (!StringUtils.hasText(evidenceMemoryIds)) {
      return null;
    }
    String first = evidenceMemoryIds.split(",")[0].trim();
    try {
      return Long.parseLong(first);
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** 从候选的 {@code condition_json} 读取字符串字段。 */
  private String readCondition(HypothesisRule rule, String key) {
    Map<String, Object> condition = rule.getConditionJson();
    if (condition == null) {
      return null;
    }
    Object value = condition.get(key);
    return value == null ? null : String.valueOf(value);
  }
}
