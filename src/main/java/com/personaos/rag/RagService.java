package com.personaos.rag;

import com.personaos.context.ContextBlock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * RAG 入库与检索服务（PostgreSQL + pgvector）。
 *
 * <p>替代系统说明里原计划的 Chroma：用 PostgreSQL 的 pgvector 扩展做向量存储与相似检索， 避免再引入一个独立向量库。提供管理 ingest/search
 * 与隔离社交召回；与 {@code ContextAssembler} 的整合通过 ContextBlock 注入提示词，召回前必须校验主体可见域。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagService {

  private static final int MAX_TOP_K = 50;

  private final EmbeddingService embeddingService;
  private final RagDocumentMapper ragDocumentMapper;
  private final com.personaos.owner.OwnerIdentityService ownerIdentity;

  /**
   * 入库一条知识片段：嵌入 → 写入向量列。
   *
   * @return 新片段 ID
   */
  public Long ingest(String content, String sourceType, String sourceId) {
    return ingestScoped(content, sourceType, sourceId, "OWNER_PRIVATE", null, null);
  }

  /** 主人身份从服务端配置解析；前端只能选择可见范围，不能指定其他 owner。 */
  public Long ingestScoped(
      String content,
      String sourceType,
      String sourceId,
      String visibility,
      String subjectType,
      String subjectId) {
    if (content == null || content.isBlank() || content.length() > 100000)
      throw com.personaos.infra.ApiProblemException.invalid("知识正文长度必须为 1-100000");
    if (!java.util.Set.of("OWNER_PRIVATE", "OWNER_SHARED", "SUBJECT_PRIVATE").contains(visibility))
      throw com.personaos.infra.ApiProblemException.invalid("知识可见范围无效");
    if ("SUBJECT_PRIVATE".equals(visibility)
        && (subjectType == null
            || !java.util.Set.of("CONTACT", "GROUP", "OWNER").contains(subjectType)
            || subjectId == null
            || subjectId.isBlank()
            || subjectId.length() > 128))
      throw com.personaos.infra.ApiProblemException.invalid("主体私有知识必须指定有效主体");
    float[] vector = embeddingService.embed(content);
    RagDocument document =
        RagDocument.builder()
            .content(content)
            .sourceType(sourceType)
            .sourceId(sourceId)
            .ownerId(ownerIdentity.ownerKey())
            .visibility(visibility)
            .subjectType(subjectType)
            .subjectId(subjectId)
            .embedding(toVectorLiteral(vector))
            .createdAt(LocalDateTime.now())
            .build();
    ragDocumentMapper.insertDocument(document);
    log.info(
        "[rag] ingested document id={} sourceType={} dims={}",
        document.getId(),
        sourceType,
        vector.length);
    return document.getId();
  }

  /** 语义检索最相似的若干片段。 */
  public List<RagSearchResult> search(String query, int topK) {
    int k = Math.max(1, Math.min(topK, MAX_TOP_K));
    float[] vector = embeddingService.embed(query);
    return ragDocumentMapper.search(toVectorLiteral(vector), k);
  }

  /**
   * 检索并直接转成上下文块，供 social 链路注入草稿 prompt。
   *
   * <p><b>失败放行（fail-open）</b>：RAG 检索出错（如未建表、嵌入失败）只返回空列表并记日志， 绝不让 RAG 问题阻断正常的社交回复。是否调用本方法由调用方按
   * {@code personaos.rag.enabled} 决定。
   *
   * @param query 查询文本
   * @param topK 返回条数
   * @return 上下文块列表；无结果或失败时为空
   */
  public List<ContextBlock> searchAsContextBlocks(String query, int topK) {
    try {
      List<RagSearchResult> results = search(query, topK);
      List<ContextBlock> blocks = new ArrayList<>();
      for (RagSearchResult result : results) {
        if (result.getContent() == null || result.getContent().isBlank()) {
          continue;
        }
        String source = result.getSourceType() == null ? "RAG" : result.getSourceType();
        blocks.add(
            ContextBlock.of("rag_retrieval", "知识检索:" + source, result.getContent(), 28, 1200));
      }
      return blocks;
    } catch (Exception e) {
      log.warn("[rag] searchAsContextBlocks 失败，fail-open reason={}", e.getMessage());
      return List.of();
    }
  }

  /** 社交链路只能用此重载；缺失主体时不召回。旧无作用域方法仅保留管理/测试兼容。 */
  public List<ContextBlock> searchAsContextBlocks(
      String query, int topK, com.personaos.memory.longterm.model.MemorySubject subject) {
    if (subject == null) return List.of();
    try {
      var vector = embeddingService.embed(query);
      return ragDocumentMapper
          .searchVisible(
              toVectorLiteral(vector),
              subject.ownerId(),
              subject.subjectType(),
              subject.subjectId(),
              Math.max(1, Math.min(topK, MAX_TOP_K)))
          .stream()
          .filter(r -> r.getContent() != null && !r.getContent().isBlank())
          .map(
              r ->
                  ContextBlock.of(
                      "rag_retrieval", "知识检索:" + r.getSourceType(), r.getContent(), 28, 1200))
          .toList();
    } catch (Exception e) {
      log.warn("[rag] scoped recall unavailable type={}", e.getClass().getSimpleName());
      return List.of();
    }
  }

  /** 把向量转成 pgvector 文本字面量，例如 {@code [0.12,0.34]}。 */
  static String toVectorLiteral(float[] vector) {
    StringBuilder sb = new StringBuilder(vector.length * 8 + 2);
    sb.append('[');
    for (int i = 0; i < vector.length; i++) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(vector[i]);
    }
    return sb.append(']').toString();
  }
}
