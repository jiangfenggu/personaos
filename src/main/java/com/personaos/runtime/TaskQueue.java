package com.personaos.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis 任务队列。
 *
 * <p>注意：Redis 现在只承担“调度信号”的职责，真正的任务状态落在 PostgreSQL task_snapshot 表中。这样即使 Redis 队列或应用进程重启，
 * 任务最新状态和历史流转仍然可以从数据库恢复。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskQueue {

  public static final String HIGH_QUEUE = "task:queue:high";
  public static final String NORMAL_QUEUE = "task:queue:normal";

  private final StringRedisTemplate redis;
  private final TaskSubmissionStore submissionStore;
  private final ObjectMapper mapper =
      new ObjectMapper()
          .registerModule(new JavaTimeModule())
          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

  /**
   * 提交社交回复任务。普通社交消息走 normal 队列。
   *
   * @param fromId 消息发送人 ID
   * @param fromName 消息发送人昵称
   * @param content 消息正文
   * @return 创建出的任务 ID
   */
  public String submitSocialReply(String fromId, String fromName, String content) {
    return submitSocialReply("WECHAT", fromId, fromName, content);
  }

  /**
   * 经过平台认证的入站消息统一入口。稳定平台 ID 映射成请求键，与任务快照共事务提交。 不包含本机 receivedAt，避免网关重投时被误判为同键不同参数；原始平台时间与群信息必须保留。
   */
  public String submitInbound(com.personaos.model.IncomingMessage message, boolean command) {
    SocialPayload data =
        new SocialPayload(
            message.getChannel(),
            message.getFromId(),
            message.getFromName(),
            message.getContent(),
            message.isGroup(),
            message.getGroupId(),
            message.getTimestamp(),
            message.getExternalMessageId(),
            message.getExternalEventId());
    String external =
        message.getExternalEventId() != null
            ? message.getExternalEventId()
            : message.getExternalMessageId();
    String key =
        external == null || external.isBlank()
            ? null
            : com.personaos.approval.risk.RiskReviewService.fingerprint(external);
    TaskMessage task =
        TaskMessage.builder()
            .taskId(newTaskId())
            .taskType(command ? TaskTypes.OWNER_COMMAND : TaskTypes.SOCIAL_REPLY)
            .payload(toJson(data))
            .priority(command ? 1 : 3)
            .retryCount(0)
            .createdAt(LocalDateTime.now())
            .build();
    return push(
        task,
        message.getFromId(),
        message.getFromName(),
        message.getContent(),
        "inbound:" + message.getChannel(),
        key);
  }

  /**
   * 提交指定消息通道的社交回复任务。
   *
   * <p>微信、Telegram、飞书等入口都可以调用这个方法，把外部消息转换成统一的 {@code SOCIAL_REPLY} 任务。channel 会随 payload 进入 Agent
   * 和草稿审批链路， 用于决定最终从哪个平台发回消息。
   *
   * @param channel 消息来源通道，例如 {@code WECHAT}
   * @param fromId 外部平台发送人 ID
   * @param fromName 外部平台发送人展示名
   * @param content 消息正文
   * @return 创建出的任务 ID
   */
  public String submitSocialReply(String channel, String fromId, String fromName, String content) {
    String payload = toJson(new SocialPayload(channel, fromId, fromName, content));
    TaskMessage task =
        TaskMessage.builder()
            .taskId(newTaskId())
            .taskType(TaskTypes.SOCIAL_REPLY)
            .priority(3)
            .payload(payload)
            .createdAt(LocalDateTime.now())
            .retryCount(0)
            .build();
    return push(task, fromId, fromName, content);
  }

  /**
   * 提交主人即时任务。主人命令走 high 队列，优先被 Worker 消费。
   *
   * @param taskType 任务类型，例如 OWNER_COMMAND
   * @param payload 任务载荷 JSON
   * @return 创建出的任务 ID
   */
  public String submitImmediate(String taskType, String payload) {
    TaskMessage task =
        TaskMessage.builder()
            .taskId(newTaskId())
            .taskType(taskType)
            .priority(1)
            .payload(payload)
            .createdAt(LocalDateTime.now())
            .retryCount(0)
            .build();
    return push(task, null, null, null);
  }

  /**
   * 提交系统自发任务（如研究 Agent 的每日复盘）。
   *
   * <p>与主人即时命令不同，系统任务通常不紧急，应使用较低优先级走 normal 队列， 不抢占社交回复和主人命令。priority 1~2 进 high 队列，3~5 进 normal
   * 队列。
   *
   * @param taskType 任务类型，例如 {@link TaskTypes#RESEARCH_DAILY_REVIEW}
   * @param payload 任务载荷 JSON
   * @param priority 优先级：1=最高，5=最低
   * @return 创建出的任务 ID
   */
  public String submitSystemTask(String taskType, String payload, int priority) {
    return submitSystemTask(taskType, payload, priority, null, null);
  }

  /**
   * 用服务端调用域和可选请求键提交，重放同键返回原 taskId。
   *
   * @param taskType 任务类型
   * @param payload 任务载荷 JSON
   * @param priority 调度优先级
   * @param scope 可信调用域与操作
   * @param key 可选幂等键，不能作为身份认证
   * @return 已落库的任务 ID
   */
  public String submitSystemTask(
      String taskType, String payload, int priority, String scope, String key) {
    TaskMessage task =
        TaskMessage.builder()
            .taskId(newTaskId())
            .taskType(taskType)
            .priority(priority)
            .payload(payload)
            .createdAt(LocalDateTime.now())
            .retryCount(0)
            .build();
    return push(task, null, null, null, scope, key);
  }

  /**
   * 任务入队。
   *
   * <p>提交键、快照、READY 与审计在短事务内提交后才写 Redis。 Redis 失败仍返回已接收 taskId，由 Dispatcher 扫描恢复；数据库失败则不发信号。
   *
   * @param task 队列任务消息
   * @param fromId 原始发送人 ID
   * @param fromName 原始发送人昵称
   * @param content 原始任务内容
   * @return 任务 ID
   */
  private String push(TaskMessage task, String fromId, String fromName, String content) {
    return push(task, fromId, fromName, content, null, null);
  }

  private String push(
      TaskMessage task, String fromId, String fromName, String content, String scope, String key) {
    // Serialize before accepting. Once accept returns, PostgreSQL has committed a recoverable READY
    // task.
    final String json;
    try {
      json = mapper.writeValueAsString(task);
    } catch (Exception e) {
      throw new IllegalArgumentException("Cannot serialize task", e);
    }
    var accepted =
        submissionStore.accept(
            TaskState.builder()
                .taskId(task.getTaskId())
                .taskType(task.getTaskType())
                .status(TaskStatus.QUEUED)
                .currentStep(TaskStep.QUEUED)
                .fromId(fromId)
                .fromName(fromName)
                .content(content)
                // payload + priority 落库，使 Dispatcher 可在 Redis 丢信号后从 DB 重建任务。
                .payload(task.getPayload())
                .priority(task.getPriority())
                .retryCount(task.getRetryCount())
                .createdAt(LocalDateTime.now())
                .build(),
            scope,
            key);
    if (!accepted.created()) return accepted.taskId();
    try {
      String queue = task.getPriority() <= 2 ? HIGH_QUEUE : NORMAL_QUEUE;
      redis.opsForList().rightPush(queue, json);

      log.info("[队列] 任务已入队 | ID:{} 类型:{} 队列:{}", task.getTaskId(), task.getTaskType(), queue);
    } catch (Exception e) {
      // The task is accepted, not failed. Dispatcher recovers READY tasks without Redis.
      log.warn("[queue] task accepted but Redis signal delayed taskId={}", task.getTaskId(), e);
    }
    return accepted.taskId();
  }

  /**
   * 取出一个任务。Worker 总是先消费 high 队列，再消费 normal 队列。
   *
   * @return 队列中取出的任务；没有任务或反序列化失败时返回 null
   */
  public TaskMessage poll() {
    try {
      // 先从高优队列取
      String json = redis.opsForList().leftPop(HIGH_QUEUE);
      if (json == null) {
        // 高优队列空了，取普通队列
        json = redis.opsForList().leftPop(NORMAL_QUEUE);
      }
      if (json == null) {
        return null;
      }
      return mapper.readValue(json, TaskMessage.class);
    } catch (Exception e) {
      log.error("[队列] 取任务失败", e);
      return null;
    }
  }

  /**
   * 失败重试回队列。
   *
   * @param task 需要重试的任务
   * @return true 表示已经重新入队；false 表示达到重试上限或 Redis 写入失败。
   */
  public boolean requeue(TaskMessage task) {
    if (!canRetry(task)) {
      log.warn("[队列] 任务重试次数已达上限，丢弃 | ID:{}", task.getTaskId());
      return false;
    }

    task.setRetryCount(task.getRetryCount() + 1);
    return pushRetry(task);
  }

  /**
   * 判断任务是否还有重试预算。
   *
   * @param task 任务消息
   * @return true 表示还可以重投
   */
  public boolean canRetry(TaskMessage task) {
    return task.getRetryCount() < 3;
  }

  /**
   * 把已完成重试记账的任务推回 Redis 队列。
   *
   * <p>顺序约定"DB 先行、Redis 仅作唤醒信号"：调用方应先通过 {@link TaskSnapshotStore#prepareRetry} 在 PostgreSQL 落好
   * retryCount 与 READY 状态， 再调本方法。推送失败只需记录——任务已是 READY，Dispatcher 的 DB 扫描会兜底捞起。
   *
   * @param task 任务消息（retryCount 已由调用方递增）
   * @return true 表示推送成功
   */
  public boolean pushRetry(TaskMessage task) {
    try {
      String json = mapper.writeValueAsString(task);
      redis.opsForList().rightPush(NORMAL_QUEUE, json);
      log.info("[队列] 任务重新入队 | ID:{} 第{}次重试", task.getTaskId(), task.getRetryCount());
      return true;
    } catch (Exception e) {
      log.error("[Queue] requeue failed", e);
      return false;
    }
  }

  /**
   * 把对象序列化为 JSON 字符串。
   *
   * <p>这个方法主要服务 Controller 创建 OWNER_COMMAND payload。 序列化失败时返回空 JSON，避免入口层抛出底层序列化异常。
   *
   * @param obj 待序列化对象
   * @return JSON 字符串
   */
  public String toJson(Object obj) {
    try {
      return mapper.writeValueAsString(obj);
    } catch (Exception e) {
      return "{}";
    }
  }

  /**
   * 生成任务 ID。
   *
   * <p>使用完整 UUID，碰撞概率可忽略。（早期曾用 8 位前缀，现已改为完整 UUID。）
   *
   * @return 任务 ID
   */
  private String newTaskId() {
    return UUID.randomUUID().toString();
  }

  /**
   * 社交消息任务载荷。
   *
   * <p>channel 是本次新增的跨平台字段。旧构造器仍默认写入 {@code WECHAT}， 用于兼容原有测试和旧调用点。
   *
   * @param channel 消息来源通道
   * @param fromId 外部平台发送人 ID
   * @param fromName 外部平台发送人展示名
   * @param content 消息正文
   */
  public record SocialPayload(
      String channel,
      String fromId,
      String fromName,
      String content,
      boolean group,
      String groupId,
      Long timestamp,
      String externalMessageId,
      String externalEventId) {
    public SocialPayload(String channel, String fromId, String fromName, String content) {
      this(channel, fromId, fromName, content, false, null, null, null, null);
    }

    /**
     * 兼容旧调用点的构造器。
     *
     * @param fromId 微信发送人 ID
     * @param fromName 微信发送人展示名
     * @param content 消息正文
     */
    public SocialPayload(String fromId, String fromName, String content) {
      this("WECHAT", fromId, fromName, content);
    }
  }
}
