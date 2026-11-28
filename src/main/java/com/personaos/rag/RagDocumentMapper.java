package com.personaos.rag;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * rag_document 表访问入口。
 *
 * <p>向量列 {@code embedding} 无法走 MyBatis-Plus 通用 CRUD，这里手写两条 SQL：入库时把 向量文本字面量用 {@code ::vector}
 * 转型；检索时用 pgvector 余弦距离算子 {@code <=>} 排序。
 *
 * <p>注意：这两条 SQL 依赖 PostgreSQL 已安装 pgvector 扩展且已建表（见 {@code db/optional/rag_pgvector.sql}）。MyBatis
 * 启动时只解析 SQL 文本、不执行，因此即便未建表 也不影响应用启动；只有在真正调用时才需要表存在。
 */
@Mapper
public interface RagDocumentMapper extends BaseMapper<RagDocument> {

  /** 插入一条知识片段。embedding 传 pgvector 文本字面量，由 {@code ::vector} 转型。 */
  @Insert(
      "INSERT INTO rag_document (content, source_type, source_id, embedding,"
          + " created_at,owner_id,visibility,subject_type,subject_id) VALUES (#{content},"
          + " #{sourceType}, #{sourceId}, #{embedding}::vector,"
          + " #{createdAt},#{ownerId},COALESCE(#{visibility},'OWNER_PRIVATE'),#{subjectType},#{subjectId})")
  @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
  int insertDocument(RagDocument document);

  /**
   * 按余弦距离检索最相似的若干片段。
   *
   * @param queryEmbedding 查询向量的文本字面量
   * @param topK 返回条数
   */
  @Select(
      "SELECT id, content, source_type, source_id, "
          + "(embedding <=> #{queryEmbedding}::vector) AS distance "
          + "FROM rag_document ORDER BY embedding <=> #{queryEmbedding}::vector LIMIT #{topK}")
  List<RagSearchResult> search(
      @Param("queryEmbedding") String queryEmbedding, @Param("topK") int topK);

  /** 先按可信主体过滤再做向量排序；不能先取 topK 后在 Java 侧过滤，否则既泄露又漏召回。 */
  @Select(
      "SELECT id,content,source_type,source_id,(embedding <=> #{embedding}::vector) AS distance"
          + " FROM rag_document WHERE owner_id=#{owner} AND (visibility='OWNER_SHARED' OR"
          + " (visibility='SUBJECT_PRIVATE' AND subject_type=#{type} AND subject_id=#{subject}))"
          + " ORDER BY embedding <=> #{embedding}::vector LIMIT #{limit}")
  List<RagSearchResult> searchVisible(
      @Param("embedding") String embedding,
      @Param("owner") String owner,
      @Param("type") String type,
      @Param("subject") String subject,
      @Param("limit") int limit);
}
