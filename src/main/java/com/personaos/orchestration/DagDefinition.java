package com.personaos.orchestration;

import java.util.List;
import java.util.Map;

/**
 * 可审核的声明式计划。节点只引用已登记能力，模型不能定义 Java 方法、Shell 命令或新增权限。 inputRefs 的键是当前输入字段，值是“上游节点.输出字段”；引用必须同时声明依赖。
 */
public record DagDefinition(int schemaVersion, List<Node> nodes) {
  public record Node(
      String key,
      String type,
      List<String> dependsOn,
      Map<String, Object> input,
      Map<String, String> inputRefs) {}
}
