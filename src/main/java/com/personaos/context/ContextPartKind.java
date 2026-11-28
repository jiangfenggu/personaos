package com.personaos.context;

/**
 * 上下文片段的业务类型。
 *
 * <p>新增这个枚举是为了让压缩器知道每段内容的来源和用途。不同类型会映射到不同的
 * 默认保护等级和压缩方式，例如用户消息默认更受保护，工具输出默认更容易被裁剪。</p>
 */
public enum ContextPartKind {
    /** 用户消息，包含当前用户输入或历史用户约束。 */
    USER_MESSAGE,
    /** assistant 历史回复，通常可以被替换或摘要。 */
    ASSISTANT_MESSAGE,
    /** 工具调用输出、日志、检索结果等大段机器生成内容。 */
    TOOL_OUTPUT,
    /** 当前任务状态或运行快照，通常需要严格保护。 */
    TASK_STATE,
    /** 长期记忆召回块。 */
    MEMORY_BLOCK,
    /** 已经折叠过的摘要块。 */
    SUMMARY_BLOCK,
    /** owner policy、persona policy 或安全边界。 */
    POLICY_BLOCK,
    /** 当前环境信息，例如时间、天气、位置。 */
    ENVIRONMENT,
    /** 无法归类的通用上下文。 */
    GENERAL
}
