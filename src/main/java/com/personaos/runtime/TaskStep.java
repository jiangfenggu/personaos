package com.personaos.runtime;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 任务当前执行步骤。
 *
 * <p>Status 说明“任务处于什么生命周期状态”，Step 说明“卡在哪个业务步骤”。 两者分开后，排障会更清楚：例如同样是 SUSPENDED， 可能是
 * AWAITING_APPROVAL，也可能是 RISK_REVIEW。
 */
@Getter
@RequiredArgsConstructor
public enum TaskStep {

  /** 刚入队，还没有被 Worker 领取。 */
  QUEUED("QUEUED"),

  /** 等待依赖、计划时间或其他调度条件满足。 */
  WAITING_DEPENDENCY("WAITING_DEPENDENCY"),

  /** 已经满足执行条件，可以被 Worker 或未来 Dispatcher 领取。 */
  READY("READY"),

  /** 失败后重新排队，等待下一次 Worker 消费。 */
  RETRY_QUEUED("RETRY_QUEUED"),

  /** Worker 已经开始执行任务。 */
  RUNNING("RUNNING"),

  /** 正在做认知决策。 */
  COGNITION("COGNITION"),

  /** 命中金融、危险操作等风险规则，等待主人判断。 */
  RISK_REVIEW("RISK_REVIEW"),
  /** 动态计划等待结构审核；与执行期间的工具审批分别展示。 */
  PLAN_REVIEW("PLAN_REVIEW"),

  /** 正在生成微信回复草稿。 */
  GENERATE_DRAFT("GENERATE_DRAFT"),

  /** 草稿已生成，等待主人 y/n/e 审批。 */
  AWAITING_APPROVAL("AWAITING_APPROVAL"),

  /** 主人审批通过，任务恢复执行。 */
  RESUMED("RESUMED"),

  /** 任务被可恢复地阻塞，等待人工处理或外部条件恢复。 */
  BLOCKED("BLOCKED"),

  /** 正在执行发送动作。 */
  SENDING("SENDING"),

  /** 任务执行完成。 */
  COMPLETED("COMPLETED"),

  /** 任务执行失败。 */
  FAILED("FAILED"),

  /** 任务已经归档，不再出现在活跃任务板中。 */
  ARCHIVED("ARCHIVED");

  @EnumValue private final String value;
}
