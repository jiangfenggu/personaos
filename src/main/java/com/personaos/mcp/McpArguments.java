package com.personaos.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.TreeSet;

/** MCP 参数校验与稳定表示，防止 JSON 字段顺序不同绕过业务步骤去重。 */
final class McpArguments {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private McpArguments() { }

    /** 只接受最多 64 KiB 的 JSON 对象，递归排序对象键，数组顺序保持不变。 */
    static String canonical(String raw) {
        if (raw != null && raw.length() > 65536) {
            throw new IllegalArgumentException("MCP arguments exceed 64 KiB");
        }
        try {
            JsonNode node = JSON.readTree(raw == null || raw.isBlank() ? "{}" : raw);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("MCP arguments must be a JSON object");
            }
            return ordered(node).toString();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid MCP arguments JSON");
        }
    }

    private static JsonNode ordered(JsonNode value) {
        if (value.isObject()) {
            ObjectNode result = JSON.createObjectNode();
            TreeSet<String> keys = new TreeSet<>();
            value.fieldNames().forEachRemaining(keys::add);
            keys.forEach(key -> result.set(key, ordered(value.get(key))));
            return result;
        }
        if (value.isArray()) {
            var result = JSON.createArrayNode();
            value.forEach(item -> result.add(ordered(item)));
            return result;
        }
        return value;
    }

    /** 摘要包含作用域分隔符，避免跨任务或跨 Agent 的步骤标识碰撞。 */
    static String requestKey(String taskId, String agent, String operation) {
        try {
            String source = JSON.writeValueAsString(new String[]{taskId, agent, operation});
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(source.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot calculate MCP request identity", e);
        }
    }
}
