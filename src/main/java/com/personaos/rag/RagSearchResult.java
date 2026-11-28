package com.personaos.rag;

import lombok.Data;

/**
 * RAG 相似检索结果。distance 为 pgvector 余弦距离（越小越相似）。
 */
@Data
public class RagSearchResult {
    private Long id;
    private String content;
    private String sourceType;
    private String sourceId;
    private Double distance;
}
