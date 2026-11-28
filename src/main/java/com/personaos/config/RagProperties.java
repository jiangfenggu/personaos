package com.personaos.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * RAG（检索增强）配置。基于 PostgreSQL + pgvector，替代系统说明里原计划的 Chroma。
 *
 * <p>默认<b>关闭</b>。启用前必须：1) 在 PostgreSQL 安装 pgvector 扩展并执行
 * {@code db/optional/rag_pgvector.sql}（建表+索引，故意不放进自动 Flyway 路径，避免未装扩展
 * 的环境启动失败）；2) 选择嵌入 provider。</p>
 *
 * <p>嵌入 provider：默认 {@code placeholder}（本地确定性哈希嵌入，<b>非语义</b>，只为打通
 * 入库/检索管线，可在无 Ollama、无云端 embedding 端点时跑通和测试）；配置 {@code ollama}
 * 走本地 {@code nomic-embed-text} 得到真正的语义向量；配置 {@code openai} 走 OpenAI-compatible
 * {@code /embeddings} 端点，并通过 {@code dimensions} 参数对齐当前 pgvector 表默认的 768 维。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.rag")
public class RagProperties {

    /** 是否启用 RAG。默认关闭。 */
    private boolean enabled = false;

    /** 默认检索返回条数。 */
    private int topK = 5;

    private Embedding embedding = new Embedding();

    @Data
    public static class Embedding {
        /** 嵌入 provider：placeholder（默认，非语义占位）| ollama（本地语义）| openai（云端语义）。 */
        private String provider = "placeholder";
        /** 向量维度。必须与 rag_document.embedding 的 vector(N) 维度一致（默认 768=nomic-embed-text）。 */
        private int dimension = 768;
        /** OpenAI-compatible embedding 基础地址。默认官方 OpenAI v1 地址，也可指向兼容网关。 */
        private String openaiBaseUrl = "https://api.openai.com/v1";
        /** OpenAI-compatible embedding API Key。为空时 openai provider 会明确失败。 */
        private String openaiApiKey = "";
        /** OpenAI embedding 模型。text-embedding-3-small 支持 dimensions 参数，适合对齐 768 维表。 */
        private String openaiModel = "text-embedding-3-small";
        /** OpenAI embedding 单次调用超时时间，单位毫秒。 */
        private int openaiTimeoutMs = 30000;
    }
}
