package com.personaos.approval.service;

import com.personaos.approval.mapper.DraftMessageMapper;
import com.personaos.channel.MessageChannelException;
import com.personaos.channel.MessageDeliveryService;
import com.personaos.owner.OwnerIdentityService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 草稿通知 outbox。PENDING 可恢复；SENDING 崩溃只能变 UNKNOWN，不能猜测网关是否已送达。 发送 token
 * 防止迟到的旧请求把人工核对后的结果覆盖。通知故障不会删除待审草稿。
 */
@Service
@RequiredArgsConstructor
public class DraftNotificationDelivery {
  private final JdbcTemplate jdbc;
  private final DraftMessageMapper drafts;
  private final MessageDeliveryService delivery;
  private final OwnerIdentityService owner;

  @Scheduled(fixedDelayString = "${personaos.draft.notification-recovery-ms:60000}")
  public void recover() {
    jdbc.update(
        "UPDATE draft_notification SET status='UNKNOWN',error='interrupted notification attempt' "
            + "WHERE status='SENDING' AND updated_at<CURRENT_TIMESTAMP-INTERVAL '5 minutes'");
    jdbc.queryForList(
            "SELECT draft_id FROM draft_notification WHERE status='PENDING' ORDER BY updated_at"
                + " LIMIT 50",
            String.class)
        .forEach(this::deliver);
  }

  public void deliver(String draftId) {
    String attempt = UUID.randomUUID().toString();
    if (jdbc.update(
            "UPDATE draft_notification SET status='SENDING',attempt=?,updated_at=CURRENT_TIMESTAMP "
                + "WHERE draft_id=? AND status='PENDING'",
            attempt,
            draftId)
        != 1) return;
    String status = "SENT", error = null;
    try {
      var draft = drafts.selectById(draftId);
      if (draft == null || !"PENDING".equals(draft.getStatus())) {
        status = "FAILED";
        error = "draft no longer pending";
      } else {
        var result =
            delivery.send(
                owner.defaultChannel(),
                owner.ownerIdFor(owner.defaultChannel()),
                "待审草稿 "
                    + draftId
                    + "\n来自："
                    + draft.getToName()
                    + "\n回复："
                    + draft.getDraftContent()
                    + "\n批准 y "
                    + draftId
                    + "；拒绝 n "
                    + draftId,
                "draft-notify-" + draftId);
        if (result == null || !result.success()) {
          status = "UNKNOWN";
          error = "delivery result unavailable";
        }
      }
    } catch (MessageChannelException e) {
      status =
          e.statusCode() >= 400 && e.statusCode() < 500 && e.statusCode() != 408
              ? "FAILED"
              : "UNKNOWN";
      error = "channel delivery failed (status=" + e.statusCode() + ")";
    } catch (Exception e) {
      status = "UNKNOWN";
      error = "notification result unavailable";
    }
    jdbc.update(
        "UPDATE draft_notification SET status=?,error=?,updated_at=CURRENT_TIMESTAMP WHERE"
            + " draft_id=? AND attempt=? AND status='SENDING'",
        status,
        error,
        draftId,
        attempt);
  }
}
