package com.personaos.security.tool;

/**
 * 工具调用的安全裁决结果。
 *
 * <p>这是接入 MCP / 执行 Agent 之前的"动作级"安全裁决。与 {@code SecurityFilter}
 * 只过滤入站消息文本不同，这里裁决的是"这个动作能不能做"。</p>
 */
public enum ToolDecision {

    /** 允许执行（仍记录审计）。对应只读、低风险动作。 */
    ALLOW,

    /** 不直接执行，先生成草稿等待主人审批。对应写操作、外部 API 调用。 */
    REQUIRE_APPROVAL,

    /** 直接拒绝。对应删除、执行 shell、资金操作等高危动作。 */
    DENY
}
