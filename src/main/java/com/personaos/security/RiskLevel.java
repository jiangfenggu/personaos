package com.personaos.security;

/**
 * 操作风险等级。
 *
 * <p>从只读公开信息到危险外部写操作逐级升高。安全切面、工具门禁与 Agent 描述符
 * 都会引用该枚举，决定是否允许自动执行或必须人工审批。</p>
 */
public enum RiskLevel {
    /** 读取公开信息，风险最低。 */
    L0_READ_PUBLIC,
    /** 读取私有信息（对话、记忆、配置等）。 */
    L1_READ_PRIVATE,
    /** 生成草稿，不直接对外发送。 */
    L2_GENERATE_DRAFT,
    /** 对外写入（发消息、写文件、调用外部 API 等）。 */
    L3_EXTERNAL_WRITE,
    /** 危险操作（删除、资金相关、不可逆变更等）。 */
    L4_DANGEROUS
}
