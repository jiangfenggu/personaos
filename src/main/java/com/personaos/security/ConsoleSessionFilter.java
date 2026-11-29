package com.personaos.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/** Adds browser-session authority while retaining platform ingress authentication and explicit API tokens. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@RequiredArgsConstructor
public class ConsoleSessionFilter extends OncePerRequestFilter {
  private final ConsoleSessionService sessions;
  private final ObjectMapper json;

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
    return !path.startsWith("/api/") || path.startsWith("/api/wechat/")
        || path.startsWith("/api/telegram/") || path.startsWith("/api/feishu/");
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
    boolean sessionRoute = path.equals("/api/console/session");
    boolean admin = sessions.authenticated(request, false);
    if ((admin || sessionRoute) && !sessions.browserOriginAllowed(request)) {
      reject(response, "CONSOLE_ORIGIN_REJECTED", "请从控制台所在的网站访问。");
      return;
    }
    boolean mutation = !Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod());
    boolean login = sessionRoute && "POST".equals(request.getMethod());
    if (admin && mutation && !login && !sessions.validCsrf(request) && !sessions.hasDirectCredential(request)) {
      reject(response, "CONSOLE_CSRF_INVALID", "登录状态已更新，请刷新页面后重试。");
      return;
    }
    request.setAttribute(ConsoleSessionService.ADMIN_REQUEST, admin);
    request.setAttribute(ConsoleSessionService.APPROVAL_REQUEST, admin && sessions.authenticated(request, true));
    if (sessionRoute) response.setHeader("Cache-Control", "no-store");
    chain.doFilter(request, response);
  }

  private void reject(HttpServletResponse response, String code, String message) throws IOException {
    response.setStatus(403);
    response.setContentType("application/json;charset=UTF-8");
    json.writeValue(response.getOutputStream(), Map.of("code", code, "message", message));
  }
}
