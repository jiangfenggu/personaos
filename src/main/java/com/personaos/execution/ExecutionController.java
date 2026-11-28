package com.personaos.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.personaos.runtime.TaskQueue;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.AdminHttpGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 执行 Agent 的 HTTP 入队入口（补齐"执行 Agent 已实现但无入队入口"的缺口）。
 *
 * <p>在此之前，{@link com.personaos.agent.ExecutionAgentWorker} 已完整实现，但全仓没有任何代码
 * 创建 {@link TaskTypes#EXECUTION_TOOL_CALL} 任务——它只能被测试触发，实际悬空。本 controller 补上
 * 一个受管理员令牌保护的入队入口，让执行 Agent 真正进入运行时闭环。</p>
 *
 * <p><b>安全边界</b>：本 controller 只负责<b>入队</b>，不直接执行工具。真正的工具调用由
 * {@code ExecutionAgentWorker} 异步消费任务后，经 {@code McpToolService} → {@code ToolGuard} 的
 * 风险裁决、审批与审计执行。也就是说，写类工具即便从这里入队，仍会被 ToolGuard 拦成待审批，
 * 不会因为有了入队入口而绕过任何安全关卡。入口本身用 {@link AdminHttpGuard} 保护。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/execution")
@RequiredArgsConstructor
public class ExecutionController {

    private final TaskQueue taskQueue;
    private final AdminHttpGuard adminHttpGuard;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 执行任务默认优先级，与内容任务一致，低于交互式社交回复。 */
    private static final int EXECUTION_PRIORITY = 5;

    /**
     * 提交一次工具调用任务，交给执行 Agent 异步执行。
     *
     * <p>请求体格式：</p>
     * <pre>{@code
     * {
     *   "toolName": "read_task_status",
     *   "arguments": {"taskId": "xxx"}
     * }
     * }</pre>
     *
     * @param token 必须匹配已配置的管理员令牌（见 {@link AdminHttpGuard}）
     * @param body 请求体，必须包含非空 {@code toolName}，可选包含 JSON 对象 {@code arguments}
     * @return 入队结果，包含 taskId 和 ACCEPTED 接收标记（不是当前任务状态）；参数非法时返回 400
     */
    public ResponseEntity<?> submitToolCall(
            String token, Map<String, Object> body) {
        return submitToolCall(token, body, null);
    }

    /** @param token 管理令牌 @param body 工具请求 @param key 同一用户意图的稳定请求键 @return 已接收任务 */
    @PostMapping("/tool-call")
    public ResponseEntity<?> submitToolCall(
            @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }

        Object toolNameRaw = body == null ? null : body.get("toolName");
        String toolName = toolNameRaw instanceof String name ? name.trim() : "";
        if (toolName.isEmpty() || toolName.length() > 128) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_PAYLOAD",
                    "message", "toolName 必须是 1-128 字符的字符串"));
        }

        Object argumentsRaw = body == null ? null : body.get("arguments");
        if (argumentsRaw != null && !(argumentsRaw instanceof Map)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_PAYLOAD",
                    "message", "arguments 必须是 JSON 对象"));
        }

        String payload = buildPayload(toolName, argumentsRaw);
        String taskId = key == null ? taskQueue.submitSystemTask(TaskTypes.EXECUTION_TOOL_CALL, payload, EXECUTION_PRIORITY)
                : taskQueue.submitSystemTask(TaskTypes.EXECUTION_TOOL_CALL, payload, EXECUTION_PRIORITY, "console:execution", key);
        log.info("[execution] enqueued tool-call task taskId={} tool={}", taskId, toolName);
        return ResponseEntity.ok(Map.of("taskId", taskId, "status", "ACCEPTED"));
    }

    /**
     * 用 Jackson 安全构造任务载荷，避免手工拼接 JSON 带来的注入风险。
     *
     * @param toolName 已校验非空的工具名
     * @param arguments 可选参数对象（Map 或 null）
     * @return 符合 {@code ExecutionAgentWorker} 载荷格式的 JSON 字符串
     */
    private String buildPayload(String toolName, Object arguments) {
        try {
            ObjectNode root = objectMapper.createObjectNode();
            root.put("toolName", toolName);
            root.set("arguments", arguments == null
                    ? objectMapper.createObjectNode()
                    : objectMapper.valueToTree(arguments));
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            // Serialization failure must never silently change the action the owner requested.
            throw new IllegalArgumentException("Cannot serialize execution arguments", e);
        }
    }
}
