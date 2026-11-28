package com.personaos.runtime;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 任务队列里的消息体
 *
 * 所有需要异步处理的任务都封装成这个对象
 * 存入 Redis List，由 TaskWorker 消费
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskMessage implements Serializable {

    /** 任务唯一ID */
    private String taskId;

    /**
     * 任务类型
     * <li>  SOCIAL_REPLY  = 生成微信回复草稿</li>
     * <li>  RESEARCH      = 信息研究/摘要</li>
     * <li>  CONTENT       = 内容生产</li>
     * <li>  EXECUTE       = 执行具体操作</li>
     */
    private String taskType;

    /** 任务优先级：1=最高（即时），5=最低（后台） */
    private int priority;

    /** 任务携带的数据（JSON字符串，不同类型内容不同） */
    private String payload;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 重试次数（失败后自动重试，最多3次） */
    private int retryCount;
}
