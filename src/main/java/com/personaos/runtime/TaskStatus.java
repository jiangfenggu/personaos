package com.personaos.runtime;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 任务生命周期的正式状态枚举。
 *
 * <p>之前任务状态用字符串散落在 TaskQueue、TaskWorker、DraftService 中，
 * 很容易写出非法状态或拼写错误。这里改成枚举后，状态集合被固定下来，
 * 后续任何新增状态都必须显式修改本文件和 TaskTransitionPolicy。</p>
 *
 * <p>{@link EnumValue} 用于告诉 MyBatis-Plus：入库时使用 value 字段，
 * 而不是 Java 枚举对象本身。数据库中仍然保存可读的字符串，例如 QUEUED。</p>
 */
@Getter
@RequiredArgsConstructor
public enum TaskStatus {

    /** 任务已经创建，但尚未确认可以被执行。 */
    QUEUED("QUEUED", false),

    /** 任务已经满足调度条件，可以被 Worker 或未来 Dispatcher 领取。 */
    READY("READY", false),

    /** Worker 已领取任务，正在执行。 */
    RUNNING("RUNNING", false),

    /** 任务主动暂停，等待主人审批或外部条件满足。 */
    SUSPENDED("SUSPENDED", false),

    /** 主人审批通过后，任务从挂起状态恢复执行。 */
    RESUMED("RESUMED", false),

    /** 任务遇到可恢复阻塞，等待人工处理或外部条件恢复。 */
    BLOCKED("BLOCKED", false),

    /** 任务已经完成，是终态。 */
    DONE("DONE", true),

    /** 任务失败且不再继续，是终态。 */
    FAILED("FAILED", true),

    /** 任务已从活跃任务板归档，但仍保留快照和流转历史。 */
    ARCHIVED("ARCHIVED", true);

    @EnumValue
    private final String value;

    /** 是否终态；终态任务不允许再次流转，避免重复发送或重复执行。 */
    private final boolean terminal;
}
