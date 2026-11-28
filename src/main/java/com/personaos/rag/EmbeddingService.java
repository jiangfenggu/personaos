package com.personaos.rag;

import com.personaos.config.RagProperties;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 嵌入 provider 选择器。
 *
 * <p>按 {@code personaos.rag.embedding.provider} 选择激活的嵌入实现，找不到则回退到
 * {@code placeholder}，保证 RAG 始终可用（即便是非语义占位）。</p>
 */
@Service
public class EmbeddingService {

    private static final String FALLBACK = "placeholder";

    private final Map<String, EmbeddingProvider> providersByName;
    private final RagProperties ragProperties;
    /**
     * 构造嵌入服务，按配置选择可用提供方。
     *
     * @param providers 已注册的嵌入提供方
     * @param ragProperties RAG 配置
     */

    public EmbeddingService(List<EmbeddingProvider> providers, RagProperties ragProperties) {
        this.providersByName = providers.stream()
                .collect(Collectors.toMap(p -> p.name().toLowerCase(Locale.ROOT), Function.identity()));
        this.ragProperties = ragProperties;
    }

    /**
     * 当前激活的嵌入 provider。
     */
    public EmbeddingProvider active() {
        String configured = ragProperties.getEmbedding().getProvider();
        String key = StringUtils.hasText(configured) ? configured.toLowerCase(Locale.ROOT) : FALLBACK;
        EmbeddingProvider provider = providersByName.get(key);
        return provider != null ? provider : providersByName.get(FALLBACK);
    }
    /**
     * 使用当前活跃提供方生成文本向量。
     *
     * @param text 输入文本
     * @return 向量
     */

    public float[] embed(String text) {
        return active().embed(text);
    }
    /**
     * 返回当前活跃提供方的向量维度。
     *
     * @return 维度
     */

    public int dimension() {
        return active().dimension();
    }
}
