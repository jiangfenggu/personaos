package com.personaos.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** Single browser login entry. Secrets never appear in URLs or client storage. */
@RestController
@RequestMapping("/api/console")
@RequiredArgsConstructor
public class ConsoleSessionController {
  private final ConsoleSessionService sessions;

  /** Return current session capabilities and the mutation token. */
  @GetMapping("/session")
  public Map<String, Object> session(HttpServletRequest request) { return sessions.describe(request); }

  /** Validate credentials before acknowledging a successful login. */
  @PostMapping("/session")
  public Map<String, Object> login(@Valid @RequestBody Login input, HttpServletRequest request) {
    return sessions.login(input.adminToken(), input.approvalToken(), request);
  }

  /** End browser authority; local access mode remains an explicit server setting. */
  @DeleteMapping("/session")
  public Map<String, Object> logout(HttpServletRequest request) {
    var session = request.getSession(false);
    if (session != null) session.invalidate();
    return Map.of("loggedOut", true);
  }

  /** Login credentials; approval access is optional and independently checked. */
  public record Login(@NotBlank @Size(max = 1024) String adminToken, @Size(max = 1024) String approvalToken) {}
}
