package com.personaos.approval.risk;

import com.personaos.security.AdminHttpGuard;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 控制台风险审核入口；管理鉴权与执行时的安全过滤分别承担不同边界。 */
@RestController
@RequestMapping("/api/risk-reviews")
@RequiredArgsConstructor
public class RiskReviewController {
  private final AdminHttpGuard guard;
  private final RiskReviewService reviews;

  @GetMapping
  public List<Map<String, Object>> list(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) Long before,
      @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "50") int limit) {
    guard.require(token);
    return reviews.list(before, status, limit);
  }

  @GetMapping("/{id}")
  public Map<String, Object> get(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable long id) {
    guard.require(token);
    return reviews.get(id);
  }

  @PostMapping("/{id}/decisions")
  public Map<String, Object> decide(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable long id,
      @Valid @RequestBody Decision input) {
    guard.require(token);
    return reviews.decide(id, input.version(), input.decision(), input.note());
  }

  public record Decision(
      @Min(1) long version, @NotBlank String decision, @Size(max = 2000) String note) {}
}
