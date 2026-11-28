package com.personaos.context;

import java.util.Optional;

/**
 * 跨轮上下文替换缓存接口。
 *
 * <p>新增这个接口是为了把 {@link ContextOptimizer} 和具体缓存后端隔离开。
 * 第一轮使用 {@link InMemoryReplacementCacheStore}，后续可以替换为 Redis 或 PostgreSQL
 * 实现，而不需要改动压缩算法。</p>
 */
public interface ReplacementCacheStore {

    /**
     * 查询某个上下文片段是否已有可复用的替换结果。
     *
     * <p>缓存 key 由 owner、session、策略版本、partId 和 contentHash 共同决定。
     * 这样可以保证同一个 owner 的同一会话中，相同内容跨轮复用；内容或策略变化时自然失效。</p>
     *
     * @param ownerId owner ID，用于隔离不同主人或工作空间
     * @param sessionId 会话 ID，用于隔离不同对话或任务线程
     * @param policyVersion 压缩策略版本
     * @param part 待压缩上下文片段
     * @return 命中的替换结果，未命中时为空
     */
    Optional<ContextReplacement> get(String ownerId, String sessionId, String policyVersion, ContextPart part);

    /**
     * 写入某个上下文片段的替换结果。
     *
     * @param ownerId owner ID
     * @param sessionId 会话 ID
     * @param policyVersion 压缩策略版本
     * @param replacement 替换结果
     */
    void put(String ownerId, String sessionId, String policyVersion, ContextReplacement replacement);
}
