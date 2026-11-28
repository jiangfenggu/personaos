package com.personaos.content;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.agent.TaskRunContext;
import com.personaos.runtime.TaskCheckpointStore;
import com.personaos.runtime.TaskSnapshotStore;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 内容实体和脚本断点共同提交；旧执行者即便刚拿到模型结果也不能再写入。 */
@Service
@RequiredArgsConstructor
public class ContentWriteStore {
  private final TaskSnapshotStore snapshots;
  private final ContentPieceMapper pieces;
  private final TaskCheckpointStore checkpoints;

  @Transactional
  public ContentPiece saveScript(TaskRunContext context, ContentPiece candidate) {
    snapshots.requireActiveClaim(context.taskId(), context.leaseOwner());
    String key = "content:script:" + context.taskId();
    var existing =
        pieces.selectOne(
            new LambdaQueryWrapper<ContentPiece>().eq(ContentPiece::getOperationKey, key));
    if (existing != null) return existing;
    var old = checkpoints.find(context.taskId(), ContentPipelineService.STEP_SCRIPT_GENERATED);
    if (old != null && old.getPayload().get("contentPieceId") instanceof Number id) {
      existing = pieces.selectById(id.longValue());
      if (existing != null) return existing;
    }
    candidate.setOperationKey(key);
    pieces.insert(candidate);
    checkpoints.save(
        context.taskId(),
        "content",
        ContentPipelineService.STEP_SCRIPT_GENERATED,
        TaskCheckpointStore.STATUS_DONE,
        Map.of(
            "contentPieceId",
            candidate.getId(),
            "topic",
            candidate.getTopic(),
            "route",
            candidate.getRoute()),
        ContentPipelineService.STEP_VIDEO_APPROVAL_REQUESTED);
    return candidate;
  }

  @Transactional
  public void update(TaskRunContext context, ContentPiece piece) {
    snapshots.requireActiveClaim(context.taskId(), context.leaseOwner());
    pieces.updateById(piece);
  }

  @Transactional
  public void checkpoint(
      TaskRunContext context, String key, String status, Map<String, Object> payload, String next) {
    snapshots.requireActiveClaim(context.taskId(), context.leaseOwner());
    checkpoints.save(context.taskId(), "content", key, status, payload, next);
  }

  /**
   * 审批关联、业务状态与等待断点原子提交。终态断点不倒退，避免早到审批结果被 Worker 的旧等待状态覆盖。 任务行先锁定；审批结果监听器也采用相同顺序，不能一边先锁内容、一边先锁任务。
   */
  @Transactional
  public void saveStage(
      TaskRunContext context,
      ContentPiece piece,
      String key,
      String status,
      Map<String, Object> payload,
      String next) {
    snapshots.requireActiveClaim(context.taskId(), context.leaseOwner());
    var checkpoint = checkpoints.find(context.taskId(), key);
    if (checkpoint != null
        && java.util.Set.of(TaskCheckpointStore.STATUS_DONE, TaskCheckpointStore.STATUS_FAILED)
            .contains(checkpoint.getStatus())) return;
    pieces.updateById(piece);
    checkpoints.save(context.taskId(), "content", key, status, payload, next);
  }
}
