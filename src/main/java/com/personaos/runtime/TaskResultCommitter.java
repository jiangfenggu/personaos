package com.personaos.runtime;

import com.personaos.agent.AgentRunResult;
import com.personaos.approval.risk.RiskReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Worker 的最终提交边界。审核记录与挂起不能拆为两个提交：否则崩溃会留下无任务的审批或无入口的挂起。 此服务不做网络调用，持锁时间只覆盖数据库写入；失败必须穿透事务代理回滚。 */
@Service
@RequiredArgsConstructor
public class TaskResultCommitter {
  private final TaskSnapshotStore snapshots;
  private final RiskReviewService reviews;

  @Transactional
  public boolean commit(TaskMessage task, AgentRunResult result, String owner) {
    if (result.currentStep() == TaskStep.RISK_REVIEW && result.status() == TaskStatus.SUSPENDED) {
      reviews.create(task, owner, result.reason());
      if (!snapshots.finishClaim(
          task.getTaskId(),
          owner,
          result.status(),
          result.currentStep(),
          result.reason(),
          result.draftId(),
          null)) throw new IllegalStateException("lease expired during risk review commit");
      return true;
    }
    return snapshots.finishClaim(
        task.getTaskId(),
        owner,
        result.status(),
        result.currentStep(),
        result.reason(),
        result.draftId(),
        null);
  }
}
