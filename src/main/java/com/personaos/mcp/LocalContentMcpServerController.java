package com.personaos.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 本地内容 MCP Server。
 *
 * <p>这是一个最小 JSON-RPC over HTTP Server，专门用于本机验证内容 Agent 的 MCP 链路。
 * 它不调用真实视频平台，也不发布到外部账号，只返回可追踪的 {@code local-video://}
 * 和 {@code local-publish://} 地址。这样可以在不引入额外 Node/Python 进程、不消耗真实平台额度的
 * 情况下，验证 {@code ContentPipelineService -> McpToolService -> ToolApprovalService ->
 * HttpJsonRpcMcpTransport -> 本控制器} 的完整路径。</p>
 *
 * <p>默认关闭，只有显式配置 {@code personaos.dev.local-mcp.enabled=true} 才注册该控制器。
 * 这避免本地验证服务和未来真实 MCP Server 混在一起。</p>
 */
@RestController
@RequestMapping("/api/dev/local-mcp")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "personaos.dev.local-mcp", name = "enabled", havingValue = "true")
public class LocalContentMcpServerController {

    private static final String JSON_RPC_VERSION = "2.0";
    private static final String TOOL_GENERATE_VIDEO = "content_generate_video";
    private static final String TOOL_PUBLISH = "content_publish";

    private final ObjectMapper objectMapper;

    /**
     * 处理 MCP JSON-RPC 请求。
     *
     * <p>当前只实现 MCP 工具发现和工具调用两个方法：{@code tools/list} 与 {@code tools/call}。
     * 这已经足够覆盖 PersonaOS 内容 Agent 的本地闭环。后续如果要模拟更多工具，应继续在这里按
     * JSON-RPC 方法扩展，而不是绕过 {@link HttpJsonRpcMcpTransport} 写测试专用逻辑。</p>
     *
     * @param request JSON-RPC 请求体
     * @return JSON-RPC 响应体
     */
    @PostMapping
    public ResponseEntity<ObjectNode> handle(@RequestBody JsonNode request) {
        if (request == null || !request.isObject()) {
            return ResponseEntity.badRequest().body(errorResponse(null, -32600, "JSON-RPC 请求体必须是对象"));
        }

        JsonNode id = request.has("id") ? request.get("id") : JsonNodeFactory.instance.nullNode();
        String method = request.path("method").asText("");
        if (!StringUtils.hasText(method)) {
            return ResponseEntity.ok(errorResponse(id, -32600, "method 不能为空"));
        }

        return switch (method) {
            case "tools/list" -> ResponseEntity.ok(successResponse(id, listToolsResult()));
            case "tools/call" -> ResponseEntity.ok(successResponse(id, callToolResult(request.path("params"))));
            default -> ResponseEntity.ok(errorResponse(id, -32601, "不支持的 MCP 方法：" + method));
        };
    }

    /**
     * 返回本地内容服务暴露的工具清单。
     *
     * @return MCP tools/list result 节点
     */
    private ObjectNode listToolsResult() {
        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode tools = result.putArray("tools");
        tools.add(toolDefinition(
                TOOL_GENERATE_VIDEO,
                "根据内容片段生成本地占位视频地址，用于验证内容 Agent 的视频 MCP 调用链。",
                videoInputSchema()));
        tools.add(toolDefinition(
                TOOL_PUBLISH,
                "根据内容片段和平台生成本地占位发布地址，用于验证内容 Agent 的发布 MCP 调用链。",
                publishInputSchema()));
        return result;
    }

    /**
     * 执行本地内容工具。
     *
     * <p>真实 MCP Server 通常会调用外部 API；这里刻意只做参数校验和确定性字符串返回。
     * 这样测试结果稳定，也不会让本地开发环境误触发真实发布动作。</p>
     *
     * @param params JSON-RPC params
     * @return MCP tools/call result 节点
     */
    private ObjectNode callToolResult(JsonNode params) {
        String toolName = params.path("name").asText("");
        JsonNode arguments = params.path("arguments");
        if (!StringUtils.hasText(toolName)) {
            return toolError("工具名不能为空");
        }
        if (!arguments.isObject()) {
            return toolError("arguments 必须是对象");
        }
        return switch (toolName) {
            case TOOL_GENERATE_VIDEO -> generateVideo(arguments);
            case TOOL_PUBLISH -> publish(arguments);
            default -> toolError("未知工具：" + toolName);
        };
    }

    /**
     * 生成本地视频占位地址。
     *
     * @param arguments 工具参数
     * @return MCP tools/call result
     */
    private ObjectNode generateVideo(JsonNode arguments) {
        long contentPieceId = arguments.path("contentPieceId").asLong(0);
        if (contentPieceId <= 0) {
            return toolError("contentPieceId 必须是正整数");
        }
        return toolText("local-video://content/" + contentPieceId);
    }

    /**
     * 生成本地发布占位地址。
     *
     * @param arguments 工具参数
     * @return MCP tools/call result
     */
    private ObjectNode publish(JsonNode arguments) {
        long contentPieceId = arguments.path("contentPieceId").asLong(0);
        if (contentPieceId <= 0) {
            return toolError("contentPieceId 必须是正整数");
        }
        String platform = arguments.path("platform").asText("draft");
        if (!StringUtils.hasText(platform)) {
            platform = "draft";
        }
        return toolText("local-publish://" + platform.trim() + "/content/" + contentPieceId);
    }
    /**
     * 工具相关（Definition）。
     *
     * @param name 参数
     * @param description 参数
     * @param inputSchema 参数
     * @return 返回值
     */

    private ObjectNode toolDefinition(String name, String description, ObjectNode inputSchema) {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put("name", name);
        tool.put("description", description);
        tool.set("inputSchema", inputSchema);
        return tool;
    }
    /**
     * 执行内部方法 videoInputSchema。
     *
     * @return 返回值
     */

    private ObjectNode videoInputSchema() {
        ObjectNode schema = objectSchema();
        ObjectNode properties = (ObjectNode) schema.get("properties");
        properties.set("contentPieceId", integerProperty("内容片段 ID，必须来自 content_piece.id。"));
        properties.set("topic", stringProperty("内容选题。"));
        properties.set("script", stringProperty("已生成的中立口播脚本。"));
        schema.putArray("required").add("contentPieceId").add("topic").add("script");
        return schema;
    }
    /**
     * 执行内部方法 publishInputSchema。
     *
     * @return 返回值
     */

    private ObjectNode publishInputSchema() {
        ObjectNode schema = objectSchema();
        ObjectNode properties = (ObjectNode) schema.get("properties");
        properties.set("contentPieceId", integerProperty("内容片段 ID，必须来自 content_piece.id。"));
        properties.set("platform", stringProperty("目标平台；本地验证建议使用 draft。"));
        properties.set("videoUrl", stringProperty("视频地址；本地验证可使用 local-video://content/{id}。"));
        schema.putArray("required").add("contentPieceId").add("platform");
        return schema;
    }
    /**
     * 执行内部方法 objectSchema。
     *
     * @return 返回值
     */

    private ObjectNode objectSchema() {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        schema.set("properties", objectMapper.createObjectNode());
        schema.put("additionalProperties", true);
        return schema;
    }
    /**
     * 执行内部方法 stringProperty。
     *
     * @param description 参数
     * @return 返回值
     */

    private ObjectNode stringProperty(String description) {
        ObjectNode property = objectMapper.createObjectNode();
        property.put("type", "string");
        property.put("description", description);
        return property;
    }
    /**
     * 执行内部方法 integerProperty。
     *
     * @param description 参数
     * @return 返回值
     */

    private ObjectNode integerProperty(String description) {
        ObjectNode property = objectMapper.createObjectNode();
        property.put("type", "integer");
        property.put("description", description);
        property.put("minimum", 1);
        return property;
    }
    /**
     * 成功处理（Response）。
     *
     * @param id 参数
     * @param result 参数
     * @return 返回值
     */

    private ObjectNode successResponse(JsonNode id, JsonNode result) {
        ObjectNode response = objectMapper.createObjectNode();
        response.put("jsonrpc", JSON_RPC_VERSION);
        response.set("id", id == null ? JsonNodeFactory.instance.nullNode() : id);
        response.set("result", result);
        return response;
    }
    /**
     * 错误处理（Response）。
     *
     * @param id 参数
     * @param code 参数
     * @param message 参数
     * @return 返回值
     */

    private ObjectNode errorResponse(JsonNode id, int code, String message) {
        ObjectNode response = objectMapper.createObjectNode();
        ObjectNode error = response.putObject("error");
        response.put("jsonrpc", JSON_RPC_VERSION);
        response.set("id", id == null ? JsonNodeFactory.instance.nullNode() : id);
        error.put("code", code);
        error.put("message", message);
        return response;
    }
    /**
     * 工具相关（Text）。
     *
     * @param text 参数
     * @return 返回值
     */

    private ObjectNode toolText(String text) {
        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode content = result.putArray("content");
        ObjectNode item = content.addObject();
        item.put("type", "text");
        item.put("text", text);
        return result;
    }
    /**
     * 工具相关（Error）。
     *
     * @param message 参数
     * @return 返回值
     */

    private ObjectNode toolError(String message) {
        ObjectNode result = toolText(message);
        result.put("isError", true);
        return result;
    }
}
