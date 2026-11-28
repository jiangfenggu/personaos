-- ============================================================================
-- RAG / pgvector 可选迁移（手动执行，故意不放进自动 Flyway 路径）
-- ============================================================================
-- 为什么不放进 db/migration：CREATE EXTENSION vector 需要 PostgreSQL 服务器已安装
-- pgvector 扩展文件。若放进自动迁移而环境未安装该扩展，Flyway 会在启动时失败，导致
-- 整个应用无法启动——比"暂时没有 RAG"严重得多。因此这里做成可选手动脚本。
--
-- 启用 RAG 的步骤：
--   1. 在 PostgreSQL 服务器安装 pgvector（如 apt install postgresql-16-pgvector
--      或从源码安装），需要有创建扩展的权限。
--   2. 对 persona_os 库执行本脚本（psql -f db/optional/rag_pgvector.sql）。
--   3. 配置 personaos.rag.enabled=true，并选择嵌入 provider：
--      placeholder 仅用于打通管线；ollama / openai 才是真语义嵌入。
--      openai provider 默认发送 dimensions=768，用 text-embedding-3-small 对齐下方 vector(768)。
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS rag_document (
    id BIGSERIAL PRIMARY KEY,
    content TEXT NOT NULL,
    source_type VARCHAR(64),
    source_id VARCHAR(128),
    -- 维度必须与 personaos.rag.embedding.dimension 一致（默认 768 = nomic-embed-text）。
    embedding vector(768),
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

-- 余弦距离近邻索引。ivfflat 需要先有数据再 ANALYZE 才能发挥作用；空表建索引也合法。
CREATE INDEX IF NOT EXISTS idx_rag_document_embedding
    ON rag_document USING ivfflat (embedding vector_cosine_ops) WITH (lists = 100);

CREATE INDEX IF NOT EXISTS idx_rag_document_source ON rag_document(source_type, source_id);

COMMENT ON TABLE rag_document IS 'RAG 知识片段 + pgvector 向量；语义检索用余弦距离算子 <=>';
