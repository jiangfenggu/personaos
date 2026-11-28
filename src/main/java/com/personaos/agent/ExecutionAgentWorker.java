package com.personaos.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.mcp.McpToolResult;
import com.personaos.mcp.McpToolService;
import com.personaos.runtime.TaskStep;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.RiskLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 执行 Agent 的最小安全落地版本。
 *
 * <p>本 Agent 只处理 {@link TaskTypes#EXECUTION_TOOL_CALL} 任务，把任务载荷
 * 解析成一次 MCP 工具调用，然后交给 {@link McpToolService}。它本身不直接访问文件、
 * 网络、数据库或浏览器，也不持有任何外部执行权限；所有工具调用必须先经过
 * {@code ToolGuard} 的风险裁决、审批和审计。</p>
 *
 * <p>状态映射保持保守：只读工具成功执行后任务完成；写类工具被裁决为待审批时任务挂起；
 * 策略拒绝、工具不存在、参数错误或执行失败时任务失败。这样第一版 Execution Agent
 * 可以进入运行时闭环，同时不会扩大系统权限面。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExecutionAgentWorker implements AgentWorker {

    /**
     * 内部方法 AgentDescriptor。
     */

    private static final AgentDescriptor DESCRIPTOR = new AgentDescriptor(
            "execution",
            "execution",
            Set.of(TaskTypes.EXECUTION_TOOL_CALL),
            1,
            RiskLevel.L1_READ_PRIVATE,
            false,
            Set.of()
    );

    private static final int MAX_ARGUMENTS_LENGTH = 8_000;

    private final McpToolService mcpToolService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 返回执行 Agent 的能力描述。
     *
     * @return 运行时调度器用于匹配任务类型、风险等级和并发边界的 Agent 描述
     */
    @Override
    public AgentDescriptor descriptor() {
        return DESCRIPTOR;
    }

    /**
     * 执行一次受 MCP/ToolGuard 保护的工具调用。
     *
     * @param context 任务运行上下文，载荷必须包含 {@code toolName}，可选包含 JSON 对象 {@code arguments}
     * @return 由 MCP 工具调用结果映射出的任务状态结果：成功完成、等待审批挂起或失败
     */
    @Override
    public AgentRunResult run(TaskRunContext context) {
        ToolCallPayload payload = parsePayload(context.payload());
        McpToolResult result = mcpToolService.callTool(
                payload.toolName(),
                payload.argumentsJson(),
                context.taskId(),
                agentName(),
                "execution-tool"
        );

        if (result.success()) {
            log.info("[Agent:execution] tool call completed task={} tool={}", context.taskId(), payload.toolName());
            return AgentRunResult.done(summary("tool call completed", result.content()));
        }
        if (result.pendingId() != null) {
            log.info("[Agent:execution] tool call pending approval task={} tool={} pendingId={}",
                    context.taskId(), payload.toolName(), result.pendingId());
            return AgentRunResult.suspended(TaskStep.AWAITING_APPROVAL,
                    "tool call pending owner approval: " + result.pendingId());
        }
        if (result.blocked()) {
            log.info("[Agent:execution] tool call blocked task={} tool={} reason={}",
                    context.taskId(), payload.toolName(), result.error());
            return AgentRunResult.failed("tool call blocked: " + result.error());
        }
        log.warn("[Agent:execution] tool call failed task={} tool={} reason={}",
                context.taskId(), payload.toolName(), result.error());
        return AgentRunResult.failed("tool call failed: " + result.error());
    }

    /**
     * 解析任务载荷并做最小输入校验。
     *
     * <p>载荷格式固定为：</p>
     *
     * <pre>{@code
     * {
     *   "toolName": "read_task_status",
     *   "arguments": {"taskId": "xxx"}
     * }
     * }</pre>
     *
     * @param rawPayload 原始任务载荷 JSON
     * @return 通过校验后的一次工具调用载荷
     * @throws IllegalArgumentException 当载荷不是合法 JSON、缺少工具名或参数不是 JSON 对象时抛出
     */
    private ToolCallPayload parsePayload(String rawPayload) {
        try {
            JsonNode root = objectMapper.readTree(rawPayload == null ? "{}" : rawPayload);
            String toolName = root.path("toolName").asText("").trim();
            if (toolName.isBlank()) {
                throw new IllegalArgumentException("execution payload requires toolName");
            }
            JsonNode arguments = root.path("arguments");
            if (!arguments.isMissingNode() && !arguments.isNull() && !arguments.isObject()) {
                throw new IllegalArgumentException("execution arguments 必须是 JSON 对象");
            }
            String argumentsJson = arguments.isMissingNode() || arguments.isNull()
                    ? "{}"
                    : objectMapper.writeValueAsString(arguments);
            if (argumentsJson.length() > MAX_ARGUMENTS_LENGTH) {
                throw new IllegalArgumentException("execution arguments too large");
            }
            return new ToolCallPayload(toolName, argumentsJson);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("invalid execution payload: " + e.getMessage(), e);
        }
    }

    /**
     * 构建适合写入任务运行记录的短摘要。
     *
     * <p>工具返回内容可能比较长，这里只保留前 120 个字符，避免把完整工具输出塞进任务状态表。
     * 完整结果应由具体工具或审计链路保存，运行时状态只保留便于排查的摘要。</p>
     *
     * @param prefix 摘要前缀，说明本次工具调用的总体结果
     * @param content 工具返回的可选文本内容
     * @return 适合写入任务运行记录的短摘要
     */
    private String summary(String prefix, String content) {
        if (content == null || content.isBlank()) {
            return prefix;
        }
        String normalized = content.replaceAll("\\s+", " ").trim();
        return normalized.length() <= 120 ? prefix + ": " + normalized : prefix + ": " + normalized.substring(0, 120);
    }

    /**
     * 单次执行工具调用的已校验载荷。
     *
     * @param toolName MCP 工具名
     * @param argumentsJson 传给工具层的 JSON 对象字符串
     */
    private record ToolCallPayload(String toolName, String argumentsJson) {
    }
}
