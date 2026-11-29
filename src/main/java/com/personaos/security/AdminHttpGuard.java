package com.personaos.security;

import com.personaos.config.AdminProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 后台管理 HTTP 入口的轻量令牌校验器。
 *
 * <p>它只保护 Controller 暴露的管理面，不替代消息级 {@link SecurityFilter}， 也不替代工具执行前的 {@code
 * ToolGuard}。未配置令牌时拒绝访问，避免配置缺失变成匿名管理。
 */
@Component
@RequiredArgsConstructor
public class AdminHttpGuard {

  /** 后台管理请求头名称。 */
  public static final String HEADER = "X-PersonaOS-Admin-Token";

  private final AdminProperties adminProperties;

  /** 新管理接口的命令式鉴权；与 guard 共用 fail-closed 规则。 */
  public void require(String token) {
    var denied = guard(token);
    if (denied != null) {
      var body = denied.getBody();
      throw new com.personaos.infra.ApiProblemException(
          denied.getStatusCode().value(),
          String.valueOf(body.get("code")),
          String.valueOf(body.get("message")));
    }
  }

  /**
   * 校验后台管理令牌。
   *
   * @param token 请求头中的令牌
   * @return 通过时返回 null；失败时返回可直接透传的错误响应
   */
  public ResponseEntity<Map<String, Object>> guard(String token) {
    if (ConsoleSessionService.requestAuthorized(false)) return null;
    if (!StringUtils.hasText(adminProperties.getToken())) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", "ADMIN_TOKEN_NOT_CONFIGURED", "message", "后台管理令牌未配置"));
    }
    if (!constantTimeEquals(adminProperties.getToken(), token)) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(
              Map.of(
                  "code", "ADMIN_TOKEN_INVALID",
                  "message", "后台管理令牌无效"));
    }
    return null;
  }

  /** Allow an earlier servlet filter to check the session authority on its explicit request. */
  public ResponseEntity<Map<String, Object>> guard(String token, jakarta.servlet.http.HttpServletRequest request) {
    return ConsoleSessionService.requestAuthorized(request, false) ? null : guard(token);
  }

  private boolean constantTimeEquals(String expected, String actual) {
    if (actual == null) {
      return false;
    }
    return MessageDigest.isEqual(
        expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
  }
}
