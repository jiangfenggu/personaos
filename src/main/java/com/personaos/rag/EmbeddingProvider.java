package com.personaos.rag;

/**
 * 文本嵌入 provider 抽象。
 *
 * <p>把"文本→向量"这件事抽出来，让 RAG 管线不绑定具体嵌入实现。当前有两个实现：
 * 本地确定性占位（{@code placeholder}，非语义）和本地 Ollama（{@code ollama}，语义）。</p>
 */
public interface EmbeddingProvider {

    /** provider 名称，用于配置选择（如 placeholder / ollama）。 */
    String name();

    /** 向量维度。必须与数据库 vector(N) 维度一致。 */
    int dimension();

    /**
     * 把文本编码为定长向量。
     *
     * @param text 输入文本
     * @return 长度为 {@link #dimension()} 的向量
     */
    float[] embed(String text);
}
