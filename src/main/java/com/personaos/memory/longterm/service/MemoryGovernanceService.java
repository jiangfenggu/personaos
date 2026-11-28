package com.personaos.memory.longterm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.memory.longterm.mapper.ExternalIdentityMapper;
import com.personaos.memory.longterm.mapper.MemoryEvidenceMapper;
import com.personaos.memory.longterm.mapper.MemoryEvolutionLogMapper;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.mapper.MemoryProfileMapper;
import com.personaos.memory.longterm.model.ExternalIdentity;
import com.personaos.memory.longterm.model.HypothesisRule;
import com.personaos.memory.longterm.model.MemoryEvidence;
import com.personaos.memory.longterm.model.MemoryEvolutionLog;
import com.personaos.memory.longterm.model.MemoryItem;
import com.personaos.memory.longterm.model.MemoryProfile;
import com.personaos.memory.longterm.model.MemoryRecallLog;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 长期记忆治理领域服务。
 *
 * <p>封装记忆条目、证据、画像、召回日志、假设规则、演化日志与外部身份的查询与状态变更， 供 {@link
 * com.personaos.memory.longterm.controller.MemoryGovernanceController} 调用。 状态变更会校验允许值，不存在时抛出 {@link
 * MemoryNotFoundException} 或参数异常。
 */
@Service
@RequiredArgsConstructor
public class MemoryGovernanceService {

  private final MemoryItemMapper memoryItemMapper;
  private final MemoryEvidenceMapper memoryEvidenceMapper;
  private final MemoryProfileMapper memoryProfileMapper;
  private final ExternalIdentityMapper externalIdentityMapper;
  private final MemoryRecallLogStore memoryRecallLogStore;
  private final MemoryEvolutionLogMapper memoryEvolutionLogMapper;
  private final HypothesisRuleService hypothesisRuleService;
  private final MemoryProfileProjector profileProjector;

  private static final Set<String> MEMORY_STATUSES =
      Set.of("ACTIVE", "SUPERSEDED", "DELETED", "CONFLICTED");
  private static final Set<String> IDENTITY_STATUSES = Set.of("ACTIVE", "DISABLED");

  /**
   * 按主人/主体/状态过滤记忆条目，按更新时间倒序返回。
   *
   * @param ownerId 主人 ID，可为空
   * @param subjectType 主体类型，可为空
   * @param subjectId 主体 ID，可为空
   * @param status 状态，可为空
   * @param limit 条数上限（钳制在合理范围）
   * @return 记忆条目列表
   */
  public List<MemoryItem> listItems(
      String ownerId, String subjectType, String subjectId, String status, int limit) {
    LambdaQueryWrapper<MemoryItem> wrapper =
        new LambdaQueryWrapper<MemoryItem>()
            .orderByDesc(MemoryItem::getUpdatedAt)
            .last("LIMIT " + clamp(limit, 1, 200));
    if (StringUtils.hasText(ownerId)) {
      wrapper.eq(MemoryItem::getOwnerId, ownerId);
    }
    if (StringUtils.hasText(subjectType)) {
      wrapper.eq(MemoryItem::getSubjectType, normalize(subjectType));
    }
    if (StringUtils.hasText(subjectId)) {
      wrapper.eq(MemoryItem::getSubjectId, subjectId);
    }
    if (StringUtils.hasText(status)) {
      wrapper.eq(MemoryItem::getStatus, normalize(status));
    }
    return memoryItemMapper.selectList(wrapper);
  }

  /**
   * 列出指定记忆的证据。
   *
   * @param memoryId 记忆 ID
   * @param limit 条数上限
   * @return 证据列表
   */
  public List<MemoryEvidence> listEvidence(Long memoryId, int limit) {
    return memoryEvidenceMapper.selectList(
        new LambdaQueryWrapper<MemoryEvidence>()
            .eq(MemoryEvidence::getMemoryId, memoryId)
            .orderByDesc(MemoryEvidence::getCreatedAt)
            .last("LIMIT " + clamp(limit, 1, 100)));
  }

  /**
   * 更新记忆条目状态。
   *
   * @param memoryId 记忆 ID
   * @param status 目标状态
   * @return 更新后的条目
   * @throws MemoryNotFoundException 记忆不存在
   * @throws IllegalArgumentException 状态非法
   */
  @Transactional
  public MemoryItem updateStatus(Long memoryId, String status) {
    String target = requireAllowedStatus(status, MEMORY_STATUSES, "memory status");
    MemoryItem hint = memoryItemMapper.selectById(memoryId);
    if (hint == null) {
      throw new MemoryNotFoundException(memoryId);
    }
    memoryItemMapper.lockSubject(hint.getOwnerId(), hint.getSubjectType(), hint.getSubjectId());
    MemoryItem item =
        memoryItemMapper.selectOne(
            new LambdaQueryWrapper<MemoryItem>()
                .eq(MemoryItem::getId, memoryId)
                .last("FOR UPDATE"));
    if (item == null) throw new MemoryNotFoundException(memoryId);
    if (target.equals(item.getStatus())) return item;
    if ("ACTIVE".equals(target)) {
      MemoryItem active =
          memoryItemMapper.selectOne(
              new LambdaQueryWrapper<MemoryItem>()
                  .eq(MemoryItem::getOwnerId, item.getOwnerId())
                  .eq(MemoryItem::getSubjectType, item.getSubjectType())
                  .eq(MemoryItem::getSubjectId, item.getSubjectId())
                  .eq(MemoryItem::getMemoryType, item.getMemoryType())
                  .apply("scope_type IS NOT DISTINCT FROM {0}", item.getScopeType())
                  .apply("scope_id IS NOT DISTINCT FROM {0}", item.getScopeId())
                  .eq(MemoryItem::getContent, item.getContent())
                  .eq(MemoryItem::getStatus, "ACTIVE")
                  .ne(MemoryItem::getId, memoryId)
                  .last("LIMIT 1"));
      if (active != null) throw new IllegalArgumentException("相同作用域已有活跃事实，不能重复恢复");
    }
    String previous = item.getStatus();
    if (memoryItemMapper.changeStatus(
            memoryId, target, "ACTIVE".equals(target) ? null : LocalDateTime.now())
        != 1) throw new IllegalStateException("memory state changed");
    if (memoryEvolutionLogMapper.insert(
            MemoryEvolutionLog.builder()
                .action("MANUAL_STATUS")
                .memoryId(memoryId)
                .detailJson(java.util.Map.of("from", previous, "to", target))
                .createdAt(LocalDateTime.now())
                .build())
        != 1) throw new IllegalStateException("memory audit failed");
    item.setStatus(target);
    profileProjector.refreshAfterMutation(item);
    // Read back SQL-managed timestamps and validTo for an accurate API response.
    return memoryItemMapper.selectById(memoryId);
  }

  /**
   * 按主体过滤记忆画像。
   *
   * @param ownerId 主人 ID，可为空
   * @param subjectType 主体类型，可为空
   * @param subjectId 主体 ID，可为空
   * @param limit 条数上限
   * @return 画像列表
   */
  public List<MemoryProfile> listProfiles(
      String ownerId, String subjectType, String subjectId, int limit) {
    LambdaQueryWrapper<MemoryProfile> wrapper =
        new LambdaQueryWrapper<MemoryProfile>()
            .orderByDesc(MemoryProfile::getUpdatedAt)
            .last("LIMIT " + clamp(limit, 1, 100));
    if (StringUtils.hasText(ownerId)) {
      wrapper.eq(MemoryProfile::getOwnerId, ownerId);
    }
    if (StringUtils.hasText(subjectType)) {
      wrapper.eq(MemoryProfile::getSubjectType, normalize(subjectType));
    }
    if (StringUtils.hasText(subjectId)) {
      wrapper.eq(MemoryProfile::getSubjectId, subjectId);
    }
    return memoryProfileMapper.selectList(wrapper);
  }

  /**
   * 查询召回审计日志。
   *
   * @param taskId 任务 ID，可为空
   * @param subjectId 主体 ID，可为空
   * @param limit 条数上限
   * @return 日志列表
   */
  public List<MemoryRecallLog> listRecallLogs(String taskId, String subjectId, int limit) {
    return memoryRecallLogStore.list(taskId, subjectId, limit);
  }

  /**
   * 查询假设规则。
   *
   * @param status 状态过滤，可为空
   * @param limit 条数上限
   * @return 假设列表
   */
  public List<HypothesisRule> listHypotheses(String status, int limit) {
    return hypothesisRuleService.list(status, limit);
  }

  /**
   * 审核假设规则并更新状态。
   *
   * @param hypothesisId 假设 ID
   * @param status 审核后状态
   * @param note 备注
   * @return 更新后的假设
   */
  public HypothesisRule reviewHypothesis(Long id, String status) {
    return hypothesisRuleService.review(id, status);
  }

  /**
   * 查询记忆演化日志。
   *
   * @param action 动作类型，可为空
   * @param memoryId 记忆 ID，可为空
   * @param limit 条数上限
   * @return 演化日志列表
   */
  public List<MemoryEvolutionLog> listEvolutionLogs(String action, Long memoryId, int limit) {
    LambdaQueryWrapper<MemoryEvolutionLog> wrapper =
        new LambdaQueryWrapper<MemoryEvolutionLog>()
            .orderByDesc(MemoryEvolutionLog::getCreatedAt)
            .last("LIMIT " + clamp(limit, 1, 200));
    if (StringUtils.hasText(action)) {
      wrapper.eq(MemoryEvolutionLog::getAction, normalize(action));
    }
    if (memoryId != null) {
      wrapper.eq(MemoryEvolutionLog::getMemoryId, memoryId);
    }
    return memoryEvolutionLogMapper.selectList(wrapper);
  }

  /**
   * 查询外部身份映射。
   *
   * @param ownerId 主人 ID，可为空
   * @param channel 渠道，可为空
   * @param externalId 外部 ID，可为空
   * @param limit 条数上限
   * @return 身份列表
   */
  public List<ExternalIdentity> listIdentities(
      String ownerId, String channel, String externalId, int limit) {
    LambdaQueryWrapper<ExternalIdentity> wrapper =
        new LambdaQueryWrapper<ExternalIdentity>()
            .orderByDesc(ExternalIdentity::getUpdatedAt)
            .last("LIMIT " + clamp(limit, 1, 200));
    if (StringUtils.hasText(ownerId)) {
      wrapper.eq(ExternalIdentity::getOwnerId, ownerId);
    }
    if (StringUtils.hasText(channel)) {
      wrapper.eq(ExternalIdentity::getChannel, normalize(channel));
    }
    if (StringUtils.hasText(externalId)) {
      wrapper.eq(ExternalIdentity::getExternalId, externalId);
    }
    return externalIdentityMapper.selectList(wrapper);
  }

  /**
   * 按 owner+channel+externalId 创建或更新身份映射。
   *
   * @param command 映射命令
   * @return 持久化后的身份
   * @throws IllegalArgumentException 必填字段缺失
   */
  public ExternalIdentity upsertIdentity(IdentityMappingCommand command) {
    validateIdentityCommand(command);
    String normalizedSubjectType = normalize(command.subjectType());
    String normalizedChannel = normalize(command.channel());
    LocalDateTime now = LocalDateTime.now();

    ExternalIdentity existing =
        externalIdentityMapper.selectOne(
            new LambdaQueryWrapper<ExternalIdentity>()
                .eq(ExternalIdentity::getOwnerId, command.ownerId())
                .eq(ExternalIdentity::getChannel, normalizedChannel)
                .eq(ExternalIdentity::getExternalId, command.externalId())
                .last("LIMIT 1"));

    if (existing == null) {
      ExternalIdentity created =
          ExternalIdentity.builder()
              .ownerId(command.ownerId())
              .subjectType(normalizedSubjectType)
              .subjectId(command.subjectId())
              .channel(normalizedChannel)
              .externalId(command.externalId())
              .displayName(command.displayName())
              .status("ACTIVE")
              .createdAt(now)
              .updatedAt(now)
              .build();
      externalIdentityMapper.insert(created);
      return created;
    }

    existing.setSubjectType(normalizedSubjectType);
    existing.setSubjectId(command.subjectId());
    existing.setDisplayName(command.displayName());
    existing.setStatus("ACTIVE");
    existing.setUpdatedAt(now);
    externalIdentityMapper.updateById(existing);
    return existing;
  }

  /**
   * 更新身份映射状态。
   *
   * @param identityId 身份 ID
   * @param status 目标状态
   * @return 更新后的身份
   * @throws IllegalArgumentException 身份不存在或状态非法
   */
  public ExternalIdentity updateIdentityStatus(Long identityId, String status) {
    ExternalIdentity identity = externalIdentityMapper.selectById(identityId);
    if (identity == null) {
      throw new IllegalArgumentException("identity not found: " + identityId);
    }
    identity.setStatus(requireAllowedStatus(status, IDENTITY_STATUSES, "identity status"));
    identity.setUpdatedAt(LocalDateTime.now());
    externalIdentityMapper.updateById(identity);
    return identity;
  }

  /** 管理页面仅维护当前主人域；其他 owner 的记录不可通过猜测 ID 修改。 */
  public ExternalIdentity updateIdentityStatus(Long identityId, String status, String ownerId) {
    ExternalIdentity identity = externalIdentityMapper.selectById(identityId);
    if (identity == null || !java.util.Objects.equals(ownerId, identity.getOwnerId()))
      throw com.personaos.infra.ApiProblemException.missing("身份映射不存在");
    return updateIdentityStatus(identityId, status);
  }

  /**
   * 外部身份映射写入命令。
   *
   * @param ownerId 主人 ID
   * @param subjectType 主体类型
   * @param subjectId 主体 ID
   * @param channel 渠道
   * @param externalId 外部用户 ID
   * @param displayName 显示名，可为空
   */
  public record IdentityMappingCommand(
      String ownerId,
      String subjectType,
      String subjectId,
      String channel,
      String externalId,
      String displayName) {}

  /**
   * 将字符串 trim 并转大写；空值原样返回。
   *
   * @param value 原始值
   * @return 规范化值
   */
  private String normalize(String value) {
    return StringUtils.hasText(value) ? value.trim().toUpperCase(Locale.ROOT) : value;
  }

  /**
   * 校验状态是否在允许集合内。
   *
   * @param status 原始状态
   * @param allowed 允许集合
   * @param label 错误信息标签
   * @return 规范化后的状态
   * @throws IllegalArgumentException 状态非法
   */
  private String requireAllowedStatus(String status, Set<String> allowed, String label) {
    String normalized = normalize(status);
    if (!allowed.contains(normalized)) {
      throw new IllegalArgumentException("invalid " + label + ": " + status);
    }
    return normalized;
  }

  /**
   * 校验身份映射命令必填字段。
   *
   * @param command 命令
   * @throws IllegalArgumentException 字段缺失
   */
  private void validateIdentityCommand(IdentityMappingCommand command) {
    if (command == null
        || !StringUtils.hasText(command.ownerId())
        || !StringUtils.hasText(command.subjectType())
        || !StringUtils.hasText(command.subjectId())
        || !StringUtils.hasText(command.channel())
        || !StringUtils.hasText(command.externalId())) {
      throw new IllegalArgumentException(
          "ownerId, subjectType, subjectId, channel and externalId are required");
    }
  }

  /**
   * 将整数钳制在 [min, max]。
   *
   * @param value 原始值
   * @param min 下限
   * @param max 上限
   * @return 钳制结果
   */
  private int clamp(int value, int min, int max) {
    return Math.max(min, Math.min(value, max));
  }
}
