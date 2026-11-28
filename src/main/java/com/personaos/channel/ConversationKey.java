package com.personaos.channel;

import com.personaos.approval.risk.RiskReviewService;
import com.personaos.model.IncomingMessage;
import java.util.Locale;

/** 有长度前缀的坐标再哈希，避免分隔符碰撞；同名联系人、群和不同平台不能共用会话缓存。 历史裸 ID 记录保留供管理查看，不回退召回无法证明归属的旧记录。 */
public final class ConversationKey {
  private ConversationKey() {}

  public static String of(String owner, IncomingMessage message) {
    String channel =
        message.getChannel() == null ? "WECHAT" : message.getChannel().toUpperCase(Locale.ROOT);
    String identity = message.isGroup() ? message.getGroupId() : message.getFromId();
    if (identity == null || identity.isBlank())
      throw new IllegalArgumentException("conversation identity is required");
    return "v2:"
        + RiskReviewService.fingerprint(
            part(owner)
                + part(channel)
                + part(message.isGroup() ? "GROUP" : "CONTACT")
                + part(identity));
  }

  private static String part(String value) {
    return value.length() + ":" + value;
  }
}
