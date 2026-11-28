package com.personaos.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.content.ContentPipelineService;
import com.personaos.content.ContentPipelineService.ContentWorkflowResult;
import com.personaos.content.ContentPipelineService.WorkflowStatus;
import com.personaos.runtime.TaskStep;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.RiskLevel;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 内容 Agent（第四条 Agent lane）。
 *
 * <p>处理 {@code CONTENT_PRODUCTION} 任务：按选题生成中立口播脚本、创建视频工具审批、 以及按需要创建发布工具审批。<b>人格隔离</b>——它不使用 {@code
 * PersonaService} 的人格风格， 脚本由 {@link ContentPipelineService} 用中立提示生成。
 *
 * <p>descriptor 标记 {@code requiresApprovalByDefault=true} 且风险 L2：脚本产出是草稿； 视频合成与发布是外部写动作，必须通过
 * MCP/ToolGuard 创建审批，不在本 Agent 内直接执行。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContentAgentWorker implements AgentWorker {

  private static final AgentDescriptor DESCRIPTOR =
      new AgentDescriptor(
          "content",
          "content",
          Set.of(TaskTypes.CONTENT_PRODUCTION),
          1,
          RiskLevel.L2_GENERATE_DRAFT,
          true,
          Set.of());

  private static final String DEFAULT_TOPIC = "今日热点";
  private static final String DEFAULT_ACTION = "produce";
  private static final String ACTION_PUBLISH = "publish";
  private static final int MAX_TOPIC_LENGTH = 120;

  private final ContentPipelineService contentPipelineService;
  private final ObjectMapper objectMapper = new ObjectMapper();

  /**
   * 返回内容 Agent 的能力描述符。
   *
   * @return 描述符
   */
  @Override
  public AgentDescriptor descriptor() {
    return DESCRIPTOR;
  }

  /**
   * 执行内容生成类任务。
   *
   * @param context 任务运行上下文
   * @return 运行结果
   * @throws Exception 执行失败时抛出
   */
  @Override
  public AgentRunResult run(TaskRunContext context) throws Exception {
    ContentPayload payload = parsePayload(context.payload());
    ContentWorkflowResult result =
        ACTION_PUBLISH.equals(payload.action())
            ? contentPipelineService.publishClaimed(
                context, payload.contentPieceId(), payload.platform())
            : contentPipelineService.produceClaimed(context, payload.topic());
    log.info(
        "[Agent:content] workflow result task={} action={} status={} piece={}",
        context.taskId(),
        payload.action(),
        result.status(),
        result.piece() == null ? null : result.piece().getId());
    if (WorkflowStatus.SUSPENDED.equals(result.status())) {
      return AgentRunResult.suspended(TaskStep.AWAITING_APPROVAL, result.reason());
    }
    if (WorkflowStatus.FAILED.equals(result.status())) {
      return AgentRunResult.failed(result.reason());
    }
    return AgentRunResult.done(result.reason());
  }

  /**
   * 解析内容任务载荷。
   *
   * <p>默认动作是 {@code produce}：生成脚本并请求视频审批。传入 {@code action=publish} 时必须提供 {@code
   * contentPieceId}，用于给已有内容片段创建发布审批。
   *
   * @param payload 任务载荷 JSON
   * @return 归一化后的内容任务载荷
   */
  private ContentPayload parsePayload(String payload) {
    try {
      JsonNode node = objectMapper.readTree(payload == null ? "{}" : payload);
      String action = node.path("action").asText(DEFAULT_ACTION).trim().toLowerCase();
      if (ACTION_PUBLISH.equals(action)) {
        long contentPieceId = node.path("contentPieceId").asLong(0);
        if (contentPieceId <= 0) {
          throw new IllegalArgumentException("publish action requires contentPieceId");
        }
        return new ContentPayload(
            ACTION_PUBLISH, DEFAULT_TOPIC, contentPieceId, node.path("platform").asText(""));
      }
      return new ContentPayload(
          DEFAULT_ACTION,
          normalizeTopic(node.path("topic").asText("")),
          null,
          node.path("platform").asText(""));
    } catch (IllegalArgumentException e) {
      throw e;
    } catch (Exception e) {
      return new ContentPayload(DEFAULT_ACTION, DEFAULT_TOPIC, null, "");
    }
  }

  /**
   * 规范化输入值（Topic）。
   *
   * @param rawTopic 参数
   * @return 返回值
   */
  private String normalizeTopic(String rawTopic) {
    String topic = rawTopic == null ? "" : rawTopic.trim();
    if (topic.isBlank()) {
      return DEFAULT_TOPIC;
    }
    return topic.length() <= MAX_TOPIC_LENGTH ? topic : topic.substring(0, MAX_TOPIC_LENGTH);
  }

  /**
   * 内容任务载荷。
   *
   * @param action 动作：produce 或 publish
   * @param topic 选题
   * @param contentPieceId 已有内容片段 ID，仅发布动作需要
   * @param platform 目标发布平台
   */
  private record ContentPayload(
      String action, String topic, Long contentPieceId, String platform) {}
}
