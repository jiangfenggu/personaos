package com.personaos.context;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于内存 Map 的 replacement cache 实现。
 *
 * <p>新增这个类是为了让第一轮上下文压缩可以在没有 Redis/PostgreSQL 迁移的情况下跑通，
 * 同时保留和未来持久化实现一致的接口。它适合单进程开发、单元测试和早期灰度，不适合
 * 多实例部署下的长期跨轮缓存。</p>
 */
public class InMemoryReplacementCacheStore implements ReplacementCacheStore {

    /**
     * 保存替换结果的本地缓存。
     *
     * <p>字段含义对应未来缓存表的主键维度：
     * owner、session、policyVersion、partId、contentHash。</p>
     */
    private final Map<String, ContextReplacement> replacements = new ConcurrentHashMap<>();

    /**
     * {@inheritDoc}
     */
    @Override
    public Optional<ContextReplacement> get(String ownerId, String sessionId, String policyVersion, ContextPart part) {
        return Optional.ofNullable(replacements.get(cacheKey(ownerId, sessionId, policyVersion, part.partId(), part.contentHash())));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void put(String ownerId, String sessionId, String policyVersion, ContextReplacement replacement) {
        replacements.put(cacheKey(ownerId, sessionId, policyVersion, replacement.partId(), replacement.contentHash()), replacement);
    }

    /**
     * 生成内存缓存 key。
     *
     * <p>这里把所有维度拼进 key，是为了模拟未来 Redis key 或 PostgreSQL 唯一索引。
     * 注意不要只用 partId，否则同一 part 内容变化后会错误复用旧 replacement。</p>
     *
     * @param ownerId owner ID
     * @param sessionId 会话 ID
     * @param policyVersion 压缩策略版本
     * @param partId 上下文片段 ID
     * @param contentHash 上下文内容 hash
     * @return 内存缓存 key
     */
    private String cacheKey(String ownerId, String sessionId, String policyVersion, String partId, String contentHash) {
        return normalize(ownerId) + ":" + normalize(sessionId) + ":" + normalize(policyVersion) + ":" + normalize(partId) + ":" + normalize(contentHash);
    }

    /**
     * 规范化 key 维度，避免 null 进入缓存 key。
     *
     * @param value 原始值
     * @return 可拼接到 key 的值
     */
    private String normalize(String value) {
        return value == null || value.isBlank() ? "_" : value;
    }
}
