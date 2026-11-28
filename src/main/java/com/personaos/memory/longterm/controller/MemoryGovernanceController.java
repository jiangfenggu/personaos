package com.personaos.memory.longterm.controller;

import com.personaos.memory.longterm.service.MemoryGovernanceService;
import com.personaos.memory.longterm.service.MemoryNotFoundException;
import com.personaos.security.AdminHttpGuard;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 长期记忆治理 HTTP 接口。
 *
 * <p>面向运维/主人后台，统一要求管理令牌（{@link AdminHttpGuard}）。提供记忆条目、 证据、画像、召回日志、假设规则、演化日志与外部身份映射的查询与状态变更。
 */
@RestController
@RequestMapping("/api/memory")
@RequiredArgsConstructor
public class MemoryGovernanceController {

  private final MemoryGovernanceService memoryGovernanceService;
  private final AdminHttpGuard adminHttpGuard;
  private final com.personaos.owner.OwnerIdentityService owners;

  /**
   * 分页查询记忆条目。
   *
   * @param token 管理令牌
   * @param ownerId 主人 ID 过滤，可为空
   * @param subjectType 主体类型过滤，可为空
   * @param subjectId 主体 ID 过滤，可为空
   * @param status 状态过滤，可为空
   * @param limit 返回条数上限
   * @return 记忆条目列表或鉴权失败响应
   */
  @GetMapping("/items")
  public ResponseEntity<?> listItems(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) String ownerId,
      @RequestParam(required = false) String subjectType,
      @RequestParam(required = false) String subjectId,
      @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "50") int limit) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    return ResponseEntity.ok(
        memoryGovernanceService.listItems(ownerId, subjectType, subjectId, status, limit));
  }

  /**
   * 查询某条记忆关联的证据列表。
   *
   * @param token 管理令牌
   * @param memoryId 记忆 ID
   * @param limit 返回条数上限
   * @return 证据列表或鉴权失败响应
   */
  @GetMapping("/items/{memoryId}/evidence")
  public ResponseEntity<?> listEvidence(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable Long memoryId,
      @RequestParam(defaultValue = "50") int limit) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    return ResponseEntity.ok(memoryGovernanceService.listEvidence(memoryId, limit));
  }

  /**
   * 更新记忆条目状态（如 ACTIVE、ARCHIVED、REJECTED）。
   *
   * @param token 管理令牌
   * @param memoryId 记忆 ID
   * @param request 包含目标 status 的请求体
   * @return 更新后的记忆条目
   */
  @PatchMapping("/items/{memoryId}/status")
  public ResponseEntity<?> updateStatus(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable Long memoryId,
      @RequestBody UpdateStatusRequest request) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    if (request == null || !StringUtils.hasText(request.status())) {
      throw new IllegalArgumentException("status is required");
    }
    return ResponseEntity.ok(memoryGovernanceService.updateStatus(memoryId, request.status()));
  }

  /**
   * 查询记忆画像列表。
   *
   * @param token 管理令牌
   * @param ownerId 主人 ID 过滤，可为空
   * @param subjectType 主体类型过滤，可为空
   * @param subjectId 主体 ID 过滤，可为空
   * @param limit 返回条数上限
   * @return 画像列表或鉴权失败响应
   */
  @GetMapping("/profiles")
  public ResponseEntity<?> listProfiles(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) String ownerId,
      @RequestParam(required = false) String subjectType,
      @RequestParam(required = false) String subjectId,
      @RequestParam(defaultValue = "50") int limit) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    return ResponseEntity.ok(
        memoryGovernanceService.listProfiles(ownerId, subjectType, subjectId, limit));
  }

  /**
   * 查询记忆召回审计日志。
   *
   * @param token 管理令牌
   * @param taskId 任务 ID 过滤，可为空
   * @param subjectId 主体 ID 过滤，可为空
   * @param limit 返回条数上限
   * @return 召回日志列表或鉴权失败响应
   */
  @GetMapping("/recall-logs")
  public ResponseEntity<?> listRecallLogs(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) String taskId,
      @RequestParam(required = false) String subjectId,
      @RequestParam(defaultValue = "50") int limit) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    return ResponseEntity.ok(memoryGovernanceService.listRecallLogs(taskId, subjectId, limit));
  }

  /**
   * 查询假设规则列表。
   *
   * @param token 管理令牌
   * @param status 状态过滤，可为空
   * @param limit 返回条数上限
   * @return 假设规则列表或鉴权失败响应
   */
  @GetMapping("/hypotheses")
  public ResponseEntity<?> listHypotheses(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "50") int limit) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    return ResponseEntity.ok(memoryGovernanceService.listHypotheses(status, limit));
  }

  /**
   * 审核假设规则（通过/拒绝等）。
   *
   * @param token 管理令牌
   * @param hypothesisId 假设 ID
   * @param request 审核请求体
   * @return 更新后的假设规则
   */
  @PatchMapping("/hypotheses/{ruleId}/status")
  public ResponseEntity<?> reviewHypothesis(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable Long ruleId,
      @RequestBody UpdateStatusRequest request) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    if (request == null || !StringUtils.hasText(request.status())) {
      throw new IllegalArgumentException("status is required");
    }
    return ResponseEntity.ok(memoryGovernanceService.reviewHypothesis(ruleId, request.status()));
  }

  /**
   * 查询记忆演化日志。
   *
   * @param token 管理令牌
   * @param action 动作类型过滤，可为空
   * @param memoryId 记忆 ID 过滤，可为空
   * @param limit 返回条数上限
   * @return 演化日志列表或鉴权失败响应
   */
  @GetMapping("/evolution-logs")
  public ResponseEntity<?> listEvolutionLogs(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) String action,
      @RequestParam(required = false) Long memoryId,
      @RequestParam(defaultValue = "50") int limit) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    return ResponseEntity.ok(memoryGovernanceService.listEvolutionLogs(action, memoryId, limit));
  }

  /**
   * 查询外部身份映射。
   *
   * @param token 管理令牌
   * @param ownerId 主人 ID 过滤，可为空
   * @param channel 渠道过滤，可为空
   * @param externalId 外部 ID 过滤，可为空
   * @param limit 返回条数上限
   * @return 身份映射列表或鉴权失败响应
   */
  @GetMapping("/identities")
  public ResponseEntity<?> listIdentities(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) String ownerId,
      @RequestParam(required = false) String channel,
      @RequestParam(required = false) String externalId,
      @RequestParam(defaultValue = "50") int limit) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    return ResponseEntity.ok(
        memoryGovernanceService.listIdentities(ownerId, channel, externalId, limit));
  }

  /**
   * 创建或更新外部身份映射。
   *
   * @param token 管理令牌
   * @param request 映射命令体
   * @return 落库后的身份记录
   */
  @PostMapping("/identities")
  public ResponseEntity<?> upsertIdentity(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestBody IdentityMappingRequest request) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    return ResponseEntity.ok(
        memoryGovernanceService.upsertIdentity(
            new MemoryGovernanceService.IdentityMappingCommand(
                owners.ownerKey(),
                request.subjectType(),
                request.subjectId(),
                request.channel(),
                request.externalId(),
                request.displayName())));
  }

  /**
   * 更新外部身份映射状态。
   *
   * @param token 管理令牌
   * @param identityId 身份记录 ID
   * @param request 包含目标 status 的请求体
   * @return 更新后的身份记录
   */
  @PatchMapping("/identities/{identityId}/status")
  public ResponseEntity<?> updateIdentityStatus(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable Long identityId,
      @RequestBody UpdateStatusRequest request) {
    ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
    if (guard != null) {
      return guard;
    }
    if (request == null || !StringUtils.hasText(request.status())) {
      throw new IllegalArgumentException("status is required");
    }
    return ResponseEntity.ok(
        memoryGovernanceService.updateIdentityStatus(
            identityId, request.status(), owners.ownerKey()));
  }

  /**
   * 将记忆不存在异常映射为 HTTP 404。
   *
   * @param exception 记忆未找到异常
   * @return 错误响应体
   */
  @ExceptionHandler(MemoryNotFoundException.class)
  public ResponseEntity<Map<String, Object>> handleMemoryNotFound(
      MemoryNotFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(Map.of("code", "MEMORY_NOT_FOUND", "message", exception.getMessage()));
  }

  /**
   * 将非法参数异常映射为 HTTP 400。
   *
   * @param exception 参数异常
   * @return 错误响应体
   */
  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Map<String, Object>> handleBadRequest(IllegalArgumentException exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(Map.of("code", "BAD_REQUEST", "message", exception.getMessage()));
  }

  /**
   * 更新状态请求体。
   *
   * @param status 目标状态
   */
  public record UpdateStatusRequest(String status) {}

  public record IdentityMappingRequest(
      String ownerId,
      String subjectType,
      String subjectId,
      String channel,
      String externalId,
      String displayName) {}
}
