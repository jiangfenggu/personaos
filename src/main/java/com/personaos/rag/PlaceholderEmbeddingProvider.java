package com.personaos.rag;

import com.personaos.config.RagProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 确定性占位嵌入器（默认）。
 *
 * <p>把文本通过 token/字符哈希散布到定长向量并归一化。它是<b>确定性</b>的（同文本同向量），
 * 但<b>不具备语义相似度</b>——只为在没有 Ollama、没有云端 embedding 端点的环境下打通"入库→
 * 向量检索"管线、让 pgvector SQL 与上层逻辑可运行可测试。生产语义检索请改用
 * {@link OllamaEmbeddingProvider}。</p>
 */
@Component
@RequiredArgsConstructor
public class PlaceholderEmbeddingProvider implements EmbeddingProvider {

    private final RagProperties ragProperties;
    /**
     * 返回提供方名称。
     *
     * @return 名称
     */

    @Override
    public String name() {
        return "placeholder";
    }
    /**
     * 返回向量维度。
     *
     * @return 维度
     */

    @Override
    public int dimension() {
        return Math.max(1, ragProperties.getEmbedding().getDimension());
    }
    /**
     * 将文本编码为浮点向量。
     *
     * @param text 输入文本
     * @return 向量
     */

    @Override
    public float[] embed(String text) {
        int dim = dimension();
        float[] vector = new float[dim];
        String value = text == null ? "" : text.toLowerCase(Locale.ROOT);

        for (String token : value.split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            vector[Math.floorMod(token.hashCode(), dim)] += 1.0f;
        }
        // 叠加字符级特征，保证无空格/极短文本也能得到有区分度的非零向量。
        for (int i = 0; i < value.length(); i++) {
            vector[Math.floorMod(value.charAt(i) * 31 + i, dim)] += 0.5f;
        }
        return normalize(vector);
    }
    /**
     * 规范化输入值。
     *
     * @param vector 参数
     * @return 返回值
     */

    private float[] normalize(float[] vector) {
        double norm = 0.0;
        for (float component : vector) {
            norm += (double) component * component;
        }
        norm = Math.sqrt(norm);
        if (norm == 0.0) {
            vector[0] = 1.0f; // 避免全零向量（pgvector 余弦距离对零向量无意义）
            return vector;
        }
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] / norm);
        }
        return vector;
    }
}
