package com.personaos.context;

/**
 * 上下文片段保护等级。
 *
 * <p>新增这个枚举是为了显式表达“哪些内容不能丢”。压缩器先看保护等级，再看可压缩方式，
 * 从而保证用户意图、owner 指令和安全边界不会被普通预算算法误删。</p>
 */
public enum ProtectionLevel {
    /** 严格保护，永不裁剪、替换或摘要。 */
    STRICT,
    /** 预算内保护，主要用于历史用户消息；超过用户保护预算后才允许降级处理。 */
    BUDGETED,
    /** 普通保护，可在 Tier 2/Tier 3 中替换或摘要。 */
    NORMAL,
    /** 可压缩内容，通常优先处理，例如工具输出和日志。 */
    COMPRESSIBLE
}
