package com.personaos.memory.longterm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.memory.longterm.mapper.ExternalIdentityMapper;
import com.personaos.memory.longterm.model.ExternalIdentity;
import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 长期记忆主体解析器。
 *
 * <p>该类把入站消息转换成长期记忆使用的主体坐标。拆出这个类的原因是： 多平台接入后，“消息来自谁”和“记忆应该挂到谁身上”不是同一个问题。 微信、Telegram、飞书的外部 ID
 * 只是平台身份，长期记忆最终需要挂到 owner、 联系人、群组或工作空间等稳定主体上。
 *
 * <p>优先查询已启用的 external_identity 映射；没有映射时主体 ID 使用 {@code CHANNEL:externalId}。这比直接使用外部 ID
 * 更安全，因为它至少避免了 不同平台 ID 碰撞，也为后续替换成统一联系人 ID 留下单点修改位置。
 */
@Component
@RequiredArgsConstructor
public class MemorySubjectResolver {

  /** 主人自身的长期记忆主体类型。 */
  public static final String SUBJECT_OWNER = "OWNER";

  /** 单个外部联系人的长期记忆主体类型。 */
  public static final String SUBJECT_CONTACT = "CONTACT";

  /** 群聊、飞书群或工作空间的长期记忆主体类型。 */
  public static final String SUBJECT_GROUP = "GROUP";

  private final OwnerIdentityService ownerIdentityService;
  private final ExternalIdentityMapper externalIdentityMapper;

  /**
   * 从入站消息解析长期记忆主体。
   *
   * @param message 当前入站消息
   * @return 主体信息；当消息为空或缺少必要外部 ID 时返回 {@code null}
   */
  public MemorySubject resolve(IncomingMessage message) {
    if (message == null) {
      return null;
    }

    String normalizedChannel = ownerIdentityService.normalizeChannel(message.getChannel());
    String ownerId = ownerIdentityService.ownerIdFor(ownerIdentityService.defaultChannel());
    if (!StringUtils.hasText(ownerId)) {
      ownerId = "default-owner";
    }

    if (ownerIdentityService.isOwner(message)) {
      return new MemorySubject(
          ownerId, SUBJECT_OWNER, normalizedChannel + ":" + safe(message.getFromId()));
    }

    if (message.isGroup() && StringUtils.hasText(message.getGroupId())) {
      return new MemorySubject(
          ownerId,
          SUBJECT_GROUP,
          resolveMappedSubjectId(ownerId, SUBJECT_GROUP, normalizedChannel, message.getGroupId()));
    }

    if (!StringUtils.hasText(message.getFromId())) {
      return null;
    }
    return new MemorySubject(
        ownerId,
        SUBJECT_CONTACT,
        resolveMappedSubjectId(ownerId, SUBJECT_CONTACT, normalizedChannel, message.getFromId()));
  }

  /**
   * 计算当前消息的记忆作用域 ID。
   *
   * <p>群聊消息优先使用群 ID，私聊消息使用“通道:发送者 ID”。作用域用于后续按 session、task 或 channel 做更精细召回，不等同于长期主体 ID。
   *
   * @param message 当前入站消息
   * @return 作用域 ID；消息为空时返回空字符串
   */
  public String scopeIdFor(IncomingMessage message) {
    if (message == null) {
      return "";
    }
    if (message.isGroup()) {
      return safe(message.getGroupId());
    }
    return ownerIdentityService.normalizeChannel(message.getChannel())
        + ":"
        + safe(message.getFromId());
  }

  /**
   * 执行内部方法 safe。
   *
   * @param value 参数
   * @return 返回值
   */
  private String safe(String value) {
    return value == null ? "" : value;
  }

  /**
   * 解析并确定结果（MappedSubjectId）。
   *
   * @param ownerId 参数
   * @param subjectType 参数
   * @param channel 参数
   * @param externalId 参数
   * @return 返回值
   */
  private String resolveMappedSubjectId(
      String ownerId, String subjectType, String channel, String externalId) {
    ExternalIdentity identity =
        externalIdentityMapper.selectOne(
            new LambdaQueryWrapper<ExternalIdentity>()
                .eq(ExternalIdentity::getOwnerId, ownerId)
                .eq(ExternalIdentity::getSubjectType, subjectType)
                .eq(ExternalIdentity::getChannel, channel)
                .eq(ExternalIdentity::getExternalId, externalId)
                .eq(ExternalIdentity::getStatus, "ACTIVE")
                .last("LIMIT 1"));
    if (identity != null && StringUtils.hasText(identity.getSubjectId())) {
      return identity.getSubjectId();
    }
    return channel + ":" + externalId;
  }
}
