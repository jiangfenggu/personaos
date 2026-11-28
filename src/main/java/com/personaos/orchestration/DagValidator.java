package com.personaos.orchestration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.infra.ApiProblemException;
import com.personaos.mcp.McpTool;
import java.util.*;
import org.springframework.stereotype.Component;

/** 规划结果的信任边界：结构、依赖、参数与能力均由服务端验证，不相信模型声称的风险级别。 */
@Component
public class DagValidator {
  private static final Set<String> TYPES =
      Set.of("AI_CALL", "INTERNAL", "TOOL_CALL", "APPROVAL_GATE");
  private static final Set<String> INTERNAL =
      Set.of("daily_review", "collect_research", "save_report");
  private final ObjectMapper json;

  public DagValidator(ObjectMapper json) {
    this.json = json;
  }

  public DagDefinition parse(String text, List<McpTool> tools) {
    try {
      if (text == null || text.length() > 65536) throw ApiProblemException.invalid("计划为空或过长");
      var tree = json.readTree(text);
      if (!tree.isObject() || !tree.has("schemaVersion") || !tree.has("nodes"))
        throw ApiProblemException.invalid("计划字段缺失");
      var result = json.treeToValue(tree, DagDefinition.class);
      validate(result, tools);
      return result;
    } catch (ApiProblemException e) {
      throw e;
    } catch (Exception e) {
      throw ApiProblemException.invalid("计划必须是合法 JSON 对象");
    }
  }

  public void validate(DagDefinition definition, List<McpTool> tools) {
    if (definition == null
        || definition.schemaVersion() != 2
        || definition.nodes() == null
        || definition.nodes().isEmpty()
        || definition.nodes().size() > 12) throw ApiProblemException.invalid("计划版本必须为 2，节点数为 1-12");
    Map<String, DagDefinition.Node> nodes = new LinkedHashMap<>();
    for (var n : definition.nodes()) {
      if (n == null
          || n.key() == null
          || !n.key().matches("[a-zA-Z][a-zA-Z0-9_-]{0,63}")
          || nodes.put(n.key(), n) != null) throw ApiProblemException.invalid("节点名称无效或重复");
      if (!TYPES.contains(n.type())
          || n.input() == null
          || n.dependsOn() == null
          || n.inputRefs() == null) throw ApiProblemException.invalid("节点类型或输入无效");
      if (n.type().equals("INTERNAL") && !INTERNAL.contains(n.input().get("action")))
        throw ApiProblemException.invalid("内部动作不在允许清单");
      if (n.type().equals("TOOL_CALL")) {
        String name = String.valueOf(n.input().getOrDefault("toolName", ""));
        McpTool tool =
            tools.stream()
                .filter(t -> t.name().equals(name))
                .findFirst()
                .orElseThrow(() -> ApiProblemException.invalid("工具未注册: " + name));
        if (!(n.input().get("arguments") instanceof Map<?, ?> args))
          throw ApiProblemException.invalid("工具参数必须为对象");
        if (!n.inputRefs().isEmpty()) throw ApiProblemException.invalid("工具参数必须在计划中显式声明，首版不接受动态引用");
        validateArguments(tool, args);
      }
    }
    for (var n : nodes.values()) {
      if (new HashSet<>(n.dependsOn()).size() != n.dependsOn().size())
        throw ApiProblemException.invalid("依赖重复");
      for (String d : n.dependsOn())
        if (!nodes.containsKey(d) || d.equals(n.key()))
          throw ApiProblemException.invalid("依赖不存在或指向自身");
      for (var ref : n.inputRefs().entrySet()) {
        String[] parts = ref.getValue().split("\\.", 2);
        if (parts.length != 2
            || !n.dependsOn().contains(parts[0])
            || !parts[1].matches("[A-Za-z][A-Za-z0-9_]*"))
          throw ApiProblemException.invalid("输出引用必须指向直接依赖的字段");
      }
    }
    ordered(definition); // A stable topological sort also proves absence of cycles.
  }

  public List<DagDefinition.Node> ordered(DagDefinition definition) {
    List<DagDefinition.Node> result = new ArrayList<>();
    Set<String> done = new HashSet<>();
    while (result.size() < definition.nodes().size()) {
      boolean advanced = false;
      for (var n : definition.nodes())
        if (!done.contains(n.key()) && done.containsAll(n.dependsOn())) {
          result.add(n);
          done.add(n.key());
          advanced = true;
        }
      if (!advanced) throw ApiProblemException.invalid("计划存在依赖环");
    }
    return result;
  }

  /** 当前可机械验证的目标约束：显式“最近N小时”不可被模型或经验回退换成默认时间窗。 */
  public void validateGoal(DagDefinition definition, String goal) {
    var matcher =
        java.util.regex.Pattern.compile("(?:最近|过去|近)\\s*(\\d{1,4})\\s*小时")
            .matcher(goal == null ? "" : goal);
    if (!matcher.find()) return;
    int expected = Integer.parseInt(matcher.group(1));
    if (expected < 1 || expected > 720) throw ApiProblemException.invalid("研究时间窗仅支持1至720小时");
    boolean found = false;
    for (var node : definition.nodes())
      if ("INTERNAL".equals(node.type())
          && Set.of("daily_review", "collect_research").contains(node.input().get("action"))) {
        found = true;
        Object actual = node.input().get("windowHours");
        if (!(actual instanceof Number n) || n.doubleValue() != expected)
          throw ApiProblemException.invalid("目标要求windowHours=" + expected + "，计划必须原样保留");
      }
    if (!found) throw ApiProblemException.invalid("目标要求时间窗口采集，计划缺少对应节点");
  }

  /** 最小 JSON Schema 子集有明确拒绝边界；未知组合约束不能静默跳过。 */
  public void validateArguments(McpTool tool, Map<?, ?> args) {
    try {
      validateValue(json.readTree(tool.inputSchema()), json.valueToTree(args), "arguments");
    } catch (ApiProblemException e) {
      throw e;
    } catch (Exception e) {
      throw ApiProblemException.invalid("工具参数 Schema 无效");
    }
  }

  private void validateValue(
      com.fasterxml.jackson.databind.JsonNode schema,
      com.fasterxml.jackson.databind.JsonNode value,
      String path) {
    var allowed =
        Set.of(
            "type",
            "properties",
            "required",
            "additionalProperties",
            "items",
            "minItems",
            "maxItems",
            "minLength",
            "maxLength",
            "minimum",
            "maximum",
            "enum",
            "description",
            "title",
            "default",
            "examples",
            "$schema");
    schema
        .fieldNames()
        .forEachRemaining(
            key -> {
              if (!allowed.contains(key))
                throw ApiProblemException.invalid("暂不支持的工具 Schema: " + key);
            });
    if (schema.has("additionalProperties") && !schema.get("additionalProperties").isBoolean())
      throw ApiProblemException.invalid("additionalProperties 必须为布尔值");
    for (String unsupported :
        List.of("$ref", "allOf", "anyOf", "oneOf", "not", "if", "patternProperties"))
      if (schema.has(unsupported))
        throw ApiProblemException.invalid("暂不支持的工具 Schema: " + unsupported);
    String type = schema.path("type").asText("");
    boolean valid =
        switch (type) {
          case "object" -> value.isObject();
          case "array" -> value.isArray();
          case "string" -> value.isTextual();
          case "integer" -> value.isIntegralNumber();
          case "number" -> value.isNumber();
          case "boolean" -> value.isBoolean();
          case "null" -> value.isNull();
          case "" -> true;
          default -> false;
        };
    if (!valid) throw ApiProblemException.invalid(path + " 类型错误");
    if (schema.has("enum")) {
      boolean found = false;
      for (var v : schema.get("enum")) if (v.equals(value)) found = true;
      if (!found) throw ApiProblemException.invalid(path + " 枚举值错误");
    }
    if (value.isObject()) {
      for (var required : schema.path("required"))
        if (!value.has(required.asText()))
          throw ApiProblemException.invalid(path + " 缺少 " + required.asText());
      var fields = value.fields();
      while (fields.hasNext()) {
        var f = fields.next();
        var child = schema.path("properties").get(f.getKey());
        if (child != null) validateValue(child, f.getValue(), path + "." + f.getKey());
        else if (schema.has("additionalProperties")
            && schema.get("additionalProperties").isBoolean()
            && !schema.get("additionalProperties").asBoolean())
          throw ApiProblemException.invalid(path + " 含未知字段");
      }
    }
    if (value.isArray()) {
      if (value.size() > schema.path("maxItems").asInt(1000)
          || value.size() < schema.path("minItems").asInt(0))
        throw ApiProblemException.invalid(path + " 数组长度错误");
      if (schema.has("items"))
        for (var v : value) validateValue(schema.get("items"), v, path + "[]");
    }
    if (value.isTextual()
        && (value.asText().length() > schema.path("maxLength").asInt(65536)
            || value.asText().length() < schema.path("minLength").asInt(0)))
      throw ApiProblemException.invalid(path + " 文本长度错误");
    if (value.isNumber()
        && (schema.has("minimum") && value.asDouble() < schema.get("minimum").asDouble()
            || schema.has("maximum") && value.asDouble() > schema.get("maximum").asDouble()))
      throw ApiProblemException.invalid(path + " 数值越界");
  }
}
