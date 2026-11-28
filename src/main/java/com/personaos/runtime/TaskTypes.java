package com.personaos.runtime;

/** Canonical task type names used across queue, worker, agents, and controllers. */
public final class TaskTypes {
  public static final String GOAL_EXECUTION = "GOAL_EXECUTION";

  public static final String SOCIAL_REPLY = "SOCIAL_REPLY";
  public static final String OWNER_COMMAND = "OWNER_COMMAND";

  /** 研究 Agent：对系统内部运行事实生成每日复盘。只读，风险等级 L1。 */
  public static final String RESEARCH_DAILY_REVIEW = "RESEARCH_DAILY_REVIEW";

  /** 编排试点：复盘聚合 → AI 提炼行动建议 的两步计划（PlanExecutor 接管）。 */
  public static final String RESEARCH_PIPELINE = "RESEARCH_PIPELINE";

  /** 内容 Agent：按选题生成中立口播脚本（不用人格），发布走审批。 */
  public static final String CONTENT_PRODUCTION = "CONTENT_PRODUCTION";

  /** 执行 Agent：通过 MCP 工具层执行一次受 ToolGuard 保护的工具调用。 */
  public static final String EXECUTION_TOOL_CALL = "EXECUTION_TOOL_CALL";

  /** 常量类私有构造，禁止实例化。 */
  private TaskTypes() {}
}
