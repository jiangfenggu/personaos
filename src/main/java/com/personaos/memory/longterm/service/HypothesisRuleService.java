package com.personaos.memory.longterm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.memory.ProceduralMemory;
import com.personaos.memory.ProceduralMemoryMapper;
import com.personaos.memory.longterm.mapper.HypothesisRuleMapper;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.model.HypothesisRule;
import com.personaos.memory.longterm.model.MemoryItem;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 假设规则候选服务（系统说明模块 8"主动发现频繁模式，自动生成假设规则等待确认"）。
 *
 * <p>该服务只做三件事：从高稳定度记忆/执行路径<b>生成</b>候选、<b>查询</b>候选、把候选<b>确认或拒绝</b>。
 * 候选一律进 {@code hypothesis_rule} 表且状态 {@code PENDING_REVIEW}，<b>绝不自动生效</b>——
 * 主人确认后通过 RuleActivationService 提升对应事实或执行路径，审核与生效同事务提交。</p>
 *
 * <p>生成时会与已有候选去重（同 owner + ruleType + conditionKey 命中即跳过），
 * 避免夜间任务反复堆积同一条候选。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HypothesisRuleService {

    static final String RULE_TYPE_FACT = "FACT_PATTERN";
    static final String RULE_TYPE_PROCEDURAL = "PROCEDURAL_PATH";
    static final String STATUS_PENDING = "PENDING_REVIEW";
    static final String STATUS_APPROVED = "APPROVED";
    static final String STATUS_REJECTED = "REJECTED";
    /** 已确认且已成功生效：来源记忆/执行路径已被提升，或做梦跟进已记录。 */
    static final String STATUS_ACTIVATED = "ACTIVATED";

    /** 程序记忆类候选不绑定单一 owner，用系统占位符，保证 owner_id 非空且判重稳定。 */
    static final String SYSTEM_OWNER = "__SYSTEM__";

    private static final double PROCEDURAL_MIN_CONFIDENCE = 0.8;

    private final HypothesisRuleMapper hypothesisRuleMapper;
    private final MemoryItemMapper memoryItemMapper;
    private final ProceduralMemoryMapper proceduralMemoryMapper;
    private final RuleActivationService ruleActivationService;

    /**
     * 一条新生成的候选，回传给进化引擎用于写审计日志。
     *
     * @param hypothesisRuleId 新候选主键
     * @param ruleType 规则类型
     * @param evidenceMemoryId 触发该候选的主要证据记忆 ID（程序记忆候选为 null）
     */
    public record Proposal(Long hypothesisRuleId, String ruleType, Long evidenceMemoryId) {
    }

    /**
     * 从高稳定度记忆和高成功率执行路径提炼候选规则。
     *
     * @param minConfidence 事实候选的最小置信度
     * @param minSourceCount 事实候选的最小证据数
     * @param maxScan 单轮最大扫描条数
     * @return 本轮新生成（去重后真正入库）的候选列表
     */
    public List<Proposal> proposeFromMemory(double minConfidence, int minSourceCount, int maxScan) {
        List<Proposal> proposals = new ArrayList<>();
        proposals.addAll(proposeFromFacts(minConfidence, minSourceCount, maxScan));
        proposals.addAll(proposeFromProcedural(maxScan));
        return proposals;
    }

    /**
     * 从反复出现的稳定事实生成候选：高置信度 + 多证据的记忆，提炼成"IF 该主体 THEN 采纳该偏好"。
     */
    private List<Proposal> proposeFromFacts(double minConfidence, int minSourceCount, int maxScan) {
        List<MemoryItem> stable = memoryItemMapper.selectList(new LambdaQueryWrapper<MemoryItem>()
                .eq(MemoryItem::getStatus, "ACTIVE")
                .ge(MemoryItem::getConfidenceScore, minConfidence)
                .ge(MemoryItem::getSourceCount, Math.max(1, minSourceCount))
                .orderByDesc(MemoryItem::getConfidenceScore)
                .last("LIMIT " + maxScan));

        List<Proposal> proposals = new ArrayList<>();
        for (MemoryItem item : stable) {
            if (!StringUtils.hasText(item.getContent())) {
                continue;
            }
            String conditionKey = factConditionKey(item);
            if (exists(item.getOwnerId(), RULE_TYPE_FACT, conditionKey)) {
                continue;
            }
            Map<String, Object> condition = new LinkedHashMap<>();
            condition.put("conditionKey", conditionKey);
            condition.put("subjectType", item.getSubjectType());
            condition.put("subjectId", item.getSubjectId());
            Map<String, Object> action = new LinkedHashMap<>();
            action.put("kind", "ADOPT_FACT");
            action.put("fact", item.getContent());

            HypothesisRule rule = HypothesisRule.builder()
                    .ownerId(item.getOwnerId())
                    .ruleType(RULE_TYPE_FACT)
                    .conditionKey(conditionKey)
                    .conditionJson(condition)
                    .actionJson(action)
                    .evidenceMemoryIds(String.valueOf(item.getId()))
                    .confidence(item.getConfidenceScore())
                    .status(STATUS_PENDING)
                    .createdAt(LocalDateTime.now())
                    .build();
            hypothesisRuleMapper.insert(rule);
            proposals.add(new Proposal(rule.getId(), RULE_TYPE_FACT, item.getId()));
        }
        return proposals;
    }

    /**
     * 从高成功率执行路径生成候选："IF taskType=X THEN 复用该成功路径"。
     */
    private List<Proposal> proposeFromProcedural(int maxScan) {
        List<ProceduralMemory> paths = proceduralMemoryMapper.selectList(new LambdaQueryWrapper<ProceduralMemory>()
                .eq(ProceduralMemory::getSuccess, true)
                .ge(ProceduralMemory::getConfidenceScore, PROCEDURAL_MIN_CONFIDENCE)
                .orderByDesc(ProceduralMemory::getConfidenceScore)
                .last("LIMIT " + maxScan));

        List<Proposal> proposals = new ArrayList<>();
        for (ProceduralMemory path : paths) {
            if (!StringUtils.hasText(path.getTaskType())) {
                continue;
            }
            String conditionKey = "procedural|" + path.getTaskType().trim().toLowerCase(Locale.ROOT);
            // 程序记忆候选不绑定单一 owner，用系统占位符；去重按 owner + ruleType + conditionKey。
            if (exists(SYSTEM_OWNER, RULE_TYPE_PROCEDURAL, conditionKey)) {
                continue;
            }
            Map<String, Object> condition = new LinkedHashMap<>();
            condition.put("conditionKey", conditionKey);
            condition.put("taskType", path.getTaskType());
            Map<String, Object> action = new LinkedHashMap<>();
            action.put("kind", "REUSE_PATH");
            // 批准必须绑定候选生成时的来源，不能在审核时改选排名更高的路径。
            action.put("proceduralMemoryId", path.getId());
            action.put("executionPath", path.getExecutionPath());
            action.put("goalSummary", path.getTaskGoalSummary());

            HypothesisRule rule = HypothesisRule.builder()
                    .ownerId(SYSTEM_OWNER)
                    .ruleType(RULE_TYPE_PROCEDURAL)
                    .conditionKey(conditionKey)
                    .conditionJson(condition)
                    .actionJson(action)
                    .evidenceMemoryIds(null)
                    .confidence(path.getConfidenceScore())
                    .status(STATUS_PENDING)
                    .createdAt(LocalDateTime.now())
                    .build();
            hypothesisRuleMapper.insert(rule);
            proposals.add(new Proposal(rule.getId(), RULE_TYPE_PROCEDURAL, null));
        }
        return proposals;
    }

    /**
     * 列出候选规则，按创建时间倒序。
     *
     * @param status 过滤状态，为空时返回全部
     * @param limit 返回上限（1..200）
     */
    public List<HypothesisRule> list(String status, int limit) {
        LambdaQueryWrapper<HypothesisRule> wrapper = new LambdaQueryWrapper<HypothesisRule>()
                .orderByDesc(HypothesisRule::getCreatedAt)
                .last("LIMIT " + Math.max(1, Math.min(limit, 200)));
        if (StringUtils.hasText(status)) {
            wrapper.eq(HypothesisRule::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        return hypothesisRuleMapper.selectList(wrapper);
    }

    /**
     * 确认或拒绝候选。锁定候选后审核并生效，重复同结论返回原记录。
     * 已生效/已拒绝的相反决策不能覆盖；APPROVED 表示生效未完成，允许再次批准重试。
     *
     * @param id 候选主键
     * @param status 目标状态
     * @return 更新后的候选
     */
    @org.springframework.transaction.annotation.Transactional
    public HypothesisRule review(Long id, String status) {
        String normalized = StringUtils.hasText(status) ? status.trim().toUpperCase(Locale.ROOT) : "";
        if (!STATUS_APPROVED.equals(normalized) && !STATUS_REJECTED.equals(normalized)) {
            throw new IllegalArgumentException("invalid hypothesis status: " + status);
        }
        // 行锁覆盖审核和本地生效，两个并发审批不能重复修改来源记忆。
        HypothesisRule rule = hypothesisRuleMapper.selectOne(new LambdaQueryWrapper<HypothesisRule>()
                .eq(HypothesisRule::getId, id).last("FOR UPDATE"));
        if (rule == null) {
            throw new IllegalArgumentException("hypothesis rule not found: " + id);
        }
        if (STATUS_ACTIVATED.equals(rule.getStatus()) && STATUS_APPROVED.equals(normalized)
                || STATUS_REJECTED.equals(rule.getStatus()) && STATUS_REJECTED.equals(normalized)) {
            return rule;
        }
        if (!STATUS_PENDING.equals(rule.getStatus()) && !STATUS_APPROVED.equals(rule.getStatus())) {
            throw new IllegalArgumentException("hypothesis decision conflicts with current status: " + rule.getStatus());
        }
        LocalDateTime now = LocalDateTime.now();
        rule.setReviewedAt(now);

        // 拒绝：只改状态，不生效。
        if (STATUS_REJECTED.equals(normalized)) {
            rule.setStatus(STATUS_REJECTED);
            hypothesisRuleMapper.updateById(rule);
            log.info("[hypothesis-rule] 候选已拒绝 id={}", id);
            return rule;
        }

        // 确认：按类型把候选真正提升生效（采纳事实 / 复用路径 / 记录做梦跟进）。
        // 提升成功则状态推进到 ACTIVATED 并记审计；提升失败不阻断确认本身——
        // 候选保持 APPROVED，activation_note 记录失败原因，可事后重试生效。
        rule.setStatus(STATUS_APPROVED);
        RuleActivationService.ActivationResult activation = ruleActivationService.activate(rule);
        rule.setStatus(activation.success() ? STATUS_ACTIVATED : STATUS_APPROVED);
        rule.setActivatedAt(activation.success() ? now : null);
        rule.setActivationNote(activation.note());
        hypothesisRuleMapper.updateById(rule);
        log.info("[hypothesis-rule] 候选已确认 id={} 生效={} 说明={}", id, activation.success(), activation.note());
        return rule;
    }
    /**
     * 执行内部方法 exists。
     *
     * @param ownerId 参数
     * @param ruleType 参数
     * @param conditionKey 参数
     * @return 返回值
     */

    private boolean exists(String ownerId, String ruleType, String conditionKey) {
        return hypothesisRuleMapper.selectOne(new LambdaQueryWrapper<HypothesisRule>()
                .eq(HypothesisRule::getOwnerId, ownerId)
                .eq(HypothesisRule::getRuleType, ruleType)
                .eq(HypothesisRule::getConditionKey, conditionKey)
                .last("LIMIT 1")) != null;
    }
    /**
     * 执行内部方法 factConditionKey。
     *
     * @param item 参数
     * @return 返回值
     */

    private String factConditionKey(MemoryItem item) {
        String content = item.getContent() == null ? "" : item.getContent().trim().toLowerCase(Locale.ROOT);
        return "fact|" + item.getSubjectType() + "|" + item.getSubjectId() + "|" + content;
    }
}
