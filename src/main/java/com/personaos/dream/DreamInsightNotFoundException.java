package com.personaos.dream;

/**
 * 审核指定梦境洞察时未找到记录的业务异常。
 *
 * <p>{@link DreamInsightService} 在按主键查询不到 {@link DreamInsight} 时抛出；
 * {@link DreamController} 会把它转换为 {@code 404 DREAM_INSIGHT_NOT_FOUND} 响应。</p>
 */
public class DreamInsightNotFoundException extends RuntimeException {

    /**
     * 创建未找到异常。
     *
     * @param id 请求审核的 {@code dream_insight.id}
     */
    public DreamInsightNotFoundException(Long id) {
        super("dream insight not found: " + id);
    }
}
