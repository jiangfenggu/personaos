package com.personaos.social;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.agent.TaskRunContext;
import com.personaos.approval.mapper.DraftMessageMapper;
import com.personaos.approval.model.DraftMessage;
import com.personaos.model.pojo.wechat.ChatMessage;
import com.personaos.runtime.TaskEventStore;
import com.personaos.runtime.TaskSnapshotStore;
import com.personaos.wechat.mapper.ChatMessageMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 社交业务写入的短事务边界。先锁任务并校验租约，再读取业务键；任务行锁串行化同任务重跑， 唯一索引作为最后一道约束。这里不调用模型、网关或 Redis，因此不会持锁等待网络。 */
@Service
@RequiredArgsConstructor
public class SocialWriteStore {
  private final TaskSnapshotStore snapshots;
  private final ChatMessageMapper chats;
  private final DraftMessageMapper drafts;
  private final JdbcTemplate jdbc;
  private final TaskEventStore events;

  /** 稳定消息键使租约恢复重用原 chatMessageId，长期记忆不会把同一消息当成多个独立来源。 */
  @Transactional
  public ChatMessage saveMessage(TaskRunContext context, ChatMessage candidate) {
    snapshots.requireActiveClaim(context.taskId(), context.leaseOwner());
    String key = "social:message:" + context.taskId();
    var existing =
        chats.selectOne(
            new LambdaQueryWrapper<ChatMessage>().eq(ChatMessage::getOperationKey, key));
    if (existing != null) return existing;
    candidate.setOperationKey(key);
    chats.insert(candidate);
    return candidate;
  }

  /** 原子写草稿与待通知记录。重复任务忽略新模型候选，返回已经落库的可审核文本。 */
  @Transactional
  public DraftMessage saveDraft(TaskRunContext context, DraftMessage candidate) {
    snapshots.requireActiveClaim(context.taskId(), context.leaseOwner());
    String key = "social:draft:" + context.taskId();
    var existing =
        drafts.selectOne(
            new LambdaQueryWrapper<DraftMessage>().eq(DraftMessage::getOperationKey, key));
    if (existing != null) return existing;
    candidate.setTaskId(context.taskId());
    candidate.setOperationKey(key);
    candidate.setVersion(1L);
    drafts.insert(candidate);
    jdbc.update(
        "INSERT INTO draft_notification(draft_id) VALUES (?) ON CONFLICT DO NOTHING",
        candidate.getDraftId());
    // Notification delivery starts only after this transaction commits; a crash leaves a durable
    // PENDING row.
    return candidate;
  }
}
