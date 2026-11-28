package com.personaos.rag;

import com.personaos.config.RagProperties;
import com.personaos.security.AdminHttpGuard;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** RAG 入库与检索接口。RAG 未启用时返回 503，提示先安装 pgvector 并开启配置。 */
@RestController
@RequestMapping("/api/rag")
@RequiredArgsConstructor
public class RagController {

  private final RagService ragService;
  private final RagProperties ragProperties;
  private final AdminHttpGuard adminHttpGuard;

  /**
   * 将文档内容入库为可检索向量片段。
   *
   * @param token 管理令牌
   * @param request 入库请求体
   * @return 新建片段 ID，或 RAG 未启用/鉴权失败
   */
  @PostMapping("/ingest")
  public ResponseEntity<?> ingest(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestBody IngestRequest request) {
    if (!ragProperties.isEnabled()) {
      return disabled();
    }
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    Long id =
        ragService.ingestScoped(
            request.content(),
            request.sourceType(),
            request.sourceId(),
            request.visibility() == null ? "OWNER_PRIVATE" : request.visibility(),
            request.subjectType(),
            request.subjectId());
    return ResponseEntity.ok(Map.of("id", id));
  }

  /**
   * 语义检索相关文档片段。
   *
   * @param token 管理令牌
   * @param q 查询文本
   * @param k 返回条数，默认 5
   * @return 检索结果列表，或 RAG 未启用/鉴权失败
   */
  @GetMapping("/search")
  public ResponseEntity<?> search(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam String q,
      @RequestParam(defaultValue = "5") int k) {
    if (!ragProperties.isEnabled()) {
      return disabled();
    }
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    List<RagSearchResult> results = ragService.search(q, k);
    return ResponseEntity.ok(results);
  }

  /**
   * 返回 RAG 未启用时的 503 响应。
   *
   * @return 服务不可用响应
   */
  private ResponseEntity<Map<String, Object>> disabled() {
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(
            Map.of(
                "code", "RAG_DISABLED",
                "message",
                    "RAG 未启用。请先安装 pgvector、执行 db/optional/rag_pgvector.sql，并设置"
                        + " personaos.rag.enabled=true"));
  }

  /**
   * 入库请求体。
   *
   * @param content 文档正文
   * @param sourceType 来源类型
   * @param sourceId 来源 ID
   */
  public record IngestRequest(
      String content,
      String sourceType,
      String sourceId,
      String visibility,
      String subjectType,
      String subjectId) {
    public IngestRequest(String content, String sourceType, String sourceId) {
      this(content, sourceType, sourceId, "OWNER_PRIVATE", null, null);
    }
  }
}
