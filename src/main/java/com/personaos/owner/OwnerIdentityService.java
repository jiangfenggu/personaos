package com.personaos.owner;

import com.personaos.config.PersonaProperties;
import com.personaos.model.IncomingMessage;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 主人跨平台身份查询服务。
 *
 * <p>PersonaOS 的主人可能同时存在于微信、Telegram、飞书等平台。本服务把 “某个 channel 上的主人 ID 是什么”集中在一个地方，避免安全层、审批层、 Worker
 * 和认知层继续直接读取 {@code personaos.wechat.owner-id}。
 *
 * <p>兼容策略：如果新配置 {@code personaos.owner.identities.WECHAT} 为空， 则回退读取旧配置 {@code
 * personaos.wechat.owner-id}。
 */
@Service
@RequiredArgsConstructor
public class OwnerIdentityService {

  private static final String DEFAULT_CHANNEL = "WECHAT";

  private final PersonaProperties properties;

  /** 数据所有权使用默认通道的主人标识；与各平台用于认证的外部主人 ID 分开。 */
  public String ownerKey() {
    String id = ownerIdFor(defaultChannel());
    return StringUtils.hasText(id) ? id : "default-owner";
  }

  /**
   * 返回主人默认通知通道。
   *
   * @return 大写通道名，未配置时为 {@code WECHAT}
   */
  public String defaultChannel() {
    String channel = properties.getOwner().getDefaultChannel();
    return normalizeChannel(StringUtils.hasText(channel) ? channel : DEFAULT_CHANNEL);
  }

  /**
   * 查询指定通道上的主人 ID。
   *
   * @param channel 通道名
   * @return 主人在该通道上的外部 ID；未配置时返回 {@code null}
   */
  public String ownerIdFor(String channel) {
    String normalizedChannel = normalizeChannel(channel);
    String configured = ownerIdentityFromMap(normalizedChannel);
    if (StringUtils.hasText(configured)) {
      return configured;
    }
    if (DEFAULT_CHANNEL.equals(normalizedChannel)) {
      return properties.getWechat().getOwnerId();
    }
    return null;
  }

  /**
   * 判断入站消息是否来自主人。
   *
   * @param message 入站消息
   * @return 来自主人的消息返回 {@code true}
   */
  public boolean isOwner(IncomingMessage message) {
    if (message == null || !StringUtils.hasText(message.getFromId())) {
      return false;
    }
    String ownerId = ownerIdFor(message.getChannel());
    return StringUtils.hasText(ownerId) && Objects.equals(message.getFromId(), ownerId);
  }

  /**
   * 标准化通道名。
   *
   * @param channel 原始通道名
   * @return 大写通道名，空值时返回 {@code WECHAT}
   */
  public String normalizeChannel(String channel) {
    return StringUtils.hasText(channel) ? channel.trim().toUpperCase(Locale.ROOT) : DEFAULT_CHANNEL;
  }

  private String ownerIdentityFromMap(String normalizedChannel) {
    Map<String, String> identities = properties.getOwner().getIdentities();
    if (identities == null || identities.isEmpty()) {
      return null;
    }
    String exact = identities.get(normalizedChannel);
    if (StringUtils.hasText(exact)) {
      return exact;
    }
    return identities.entrySet().stream()
        .filter(entry -> normalizedChannel.equals(normalizeChannel(entry.getKey())))
        .map(Map.Entry::getValue)
        .filter(StringUtils::hasText)
        .findFirst()
        .orElse(null);
  }
}
