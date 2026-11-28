package com.personaos.rag;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * RAG 知识片段。
 *
 * <p>{@code embedding} 在 Java 侧保存为 pgvector 的文本字面量（形如 {@code [0.1,0.2,...]}）， 入库时由 {@link
 * RagDocumentMapper#insertDocument} 用 {@code ::vector} 转型写入向量列。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("rag_document")
public class RagDocument {
  private String ownerId;
  private String visibility;
  private String subjectType;
  private String subjectId;

  @TableId(value = "id", type = IdType.AUTO)
  private Long id;

  @TableField("content")
  private String content;

  @TableField("source_type")
  private String sourceType;

  @TableField("source_id")
  private String sourceId;

  /** pgvector 向量的文本字面量，例如 "[0.12,0.34,...]"。 */
  @TableField("embedding")
  private String embedding;

  @TableField("created_at")
  private LocalDateTime createdAt;
}
