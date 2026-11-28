package com.personaos.research;

import com.personaos.memory.graph.KnowledgeGraphService;
import com.personaos.security.AdminHttpGuard;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 知识治理与主动建议管理面，所有操作均需要管理身份。 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class KnowledgeOperationsController {
  private final AdminHttpGuard guard;
  private final KnowledgeGraphService graph;
  private final ProactiveSuggestionStore suggestions;
  private final ProactiveDiscoveryService discovery;
  private final com.personaos.memory.graph.GraphInferenceService inference;

  @GetMapping("/knowledge/graph")
  public Map<String, Object> graph(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) String subjectType,
      @RequestParam(required = false) String subjectId,
      @RequestParam(defaultValue = "100") int limit) {
    guard.require(token);
    return graph.graph(subjectType, subjectId, limit);
  }

  @PostMapping("/knowledge/graph/refresh")
  public Map<String, Object> refresh(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token) {
    guard.require(token);
    return graph.refresh();
  }

  @PostMapping("/knowledge/relations")
  public Map<String, Object> propose(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @Valid @RequestBody Relation input) {
    guard.require(token);
    graph.propose(input.sourceId(), input.targetId(), input.predicate(), input.evidenceIds());
    return Map.of("proposed", true);
  }

  @PostMapping("/knowledge/graph/infer")
  public Map<String, Object> infer(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @Valid @RequestBody Subject input) {
    guard.require(token);
    return inference.infer(input.subjectType(), input.subjectId());
  }

  @PostMapping("/knowledge/relations/{id}/decisions")
  public Map<String, Object> relationDecision(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable long id,
      @Valid @RequestBody Decision input) {
    guard.require(token);
    graph.decide(id, input.version(), input.decision());
    return Map.of("updated", true);
  }

  @GetMapping("/proactive/suggestions")
  public List<Map<String, Object>> suggestions(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) Long before,
      @RequestParam(defaultValue = "50") int limit) {
    guard.require(token);
    return suggestions.list(before, limit);
  }

  @PostMapping("/proactive/suggestions/{id}/decisions")
  public Map<String, Object> suggestionDecision(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable long id,
      @Valid @RequestBody Decision input) {
    guard.require(token);
    return suggestions.decide(id, input.version(), input.decision());
  }

  @PostMapping("/proactive/scan")
  public Map<String, Object> scan(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token) {
    guard.require(token);
    return discovery.scan();
  }

  @GetMapping("/contacts/watches")
  public List<Map<String, Object>> contacts(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token) {
    guard.require(token);
    return suggestions.contacts();
  }

  @PostMapping("/contacts/watches")
  public Map<String, Object> watch(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @Valid @RequestBody Watch input) {
    guard.require(token);
    suggestions.watch(input.subjectType(), input.subjectId(), input.displayName(), input.enabled());
    return Map.of("updated", true);
  }

  public record Decision(@Min(1) long version, @NotBlank String decision) {}

  public record Relation(
      @Min(1) long sourceId,
      @Min(1) long targetId,
      @NotBlank String predicate,
      @NotEmpty List<Long> evidenceIds) {}

  public record Watch(
      @NotBlank String subjectType,
      @NotBlank String subjectId,
      @NotBlank String displayName,
      boolean enabled) {}

  public record Subject(@NotBlank String subjectType, @NotBlank String subjectId) {}
}
