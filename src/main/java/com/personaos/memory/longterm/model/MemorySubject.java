package com.personaos.memory.longterm.model;

/**
 * 长期记忆主体值对象。
 *
 * <p>长期记忆不能只按平台消息 ID 存储，否则同一个现实用户在微信、Telegram、 飞书上的身份会被拆成彼此无关的几份记忆。当前通过 external_identity 映射跨平台身份，
 * 因此先把 owner、主体类型、主体 ID 统一收敛到这个值对象中，保证写入、召回、 画像聚合都使用同一套主体坐标。
 *
 * <p>该模型对应 {@code docs/archive/2026-10-25/personaos-memory-system-design-2026-06-06.md}
 * 中“多平台场景下的记忆归属设计”：长期记忆需要按 owner、联系人、群组、 主人等主体隔离，并为后续统一身份映射预留位置。
 *
 * @param ownerId 当前 PersonaOS 主人或租户标识
 * @param subjectType 记忆主体类型，例如 OWNER、CONTACT、GROUP
 * @param subjectId 带通道前缀的主体 ID，例如 WECHAT:friend_001
 */
public record MemorySubject(String ownerId, String subjectType, String subjectId) {}
