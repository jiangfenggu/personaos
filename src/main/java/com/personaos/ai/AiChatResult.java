package com.personaos.ai;

/**
 * AI 对话结果。
 *
 * <p>除了模型回复文本，还保留实际使用的路由和成功标记，便于草稿审计、成本统计和后续记忆回流。 失败时 {@code reply} 仍放兜底文案（下游展示行为不变），但调用方必须用 {@code
 * success} 判断而不是匹配文案字符串——文案会变，字段不会。
 *
 * @param reply AI 返回的回复正文；失败时为兜底提示文案
 * @param route 本次调用实际使用的模型路由
 * @param success true 表示模型真实回复；false 表示全部 provider 失败后的兜底
 * @param inputTokens 已知的输入用量；供应方未报告或回退前失败的用量无法合计时为 null
 * @param outputTokens 已知的输出用量；null 表示未知，不是零消耗
 */
public record AiChatResult(
    String reply, String route, boolean success, Long inputTokens, Long outputTokens) {
  public AiChatResult(String reply, String route, boolean success) {
    this(reply, route, success, null, null);
  }

  public static AiChatResult ok(AiCompletion result, String route) {
    return new AiChatResult(
        result.text(), route, true, result.inputTokens(), result.outputTokens());
  }

  /** 正常回复。 */
  public static AiChatResult ok(String reply, String route) {
    return new AiChatResult(reply, route, true);
  }

  /** 失败兜底：reason 直接作为展示文案。 */
  public static AiChatResult failure(String reason, String route) {
    return new AiChatResult(reason, route, false);
  }
}
