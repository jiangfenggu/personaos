package com.personaos.security;

import com.personaos.config.AdminProperties;
import com.personaos.config.McpProperties;
import com.personaos.infra.ApiProblemException;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Browser sessions keep credential fingerprints server-side; local access is explicitly loopback-only. */
@Service
@RequiredArgsConstructor
public class ConsoleSessionService {
  private static final String ADMIN = ConsoleSessionService.class.getName() + ".admin";
  private static final String APPROVAL = ConsoleSessionService.class.getName() + ".approval";
  private static final String CSRF = ConsoleSessionService.class.getName() + ".csrf";
  static final String ADMIN_REQUEST = ADMIN + ".request";
  static final String APPROVAL_REQUEST = APPROVAL + ".request";
  private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
  private final AdminProperties admin;
  private final McpProperties mcp;
  private final Environment environment;

  /** Refuse local access when a deployment can accept non-loopback connections. */
  @PostConstruct
  public void validateLocalMode() {
    if (admin.isLocalAccessEnabled() && (!environment.acceptsProfiles(Profiles.of("dev"))
        || environment.acceptsProfiles(Profiles.of("prod"))
        || !"none".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy", "none"))
        || !LOOPBACK.contains(environment.getProperty("server.address", "")))) {
      throw new IllegalStateException("Console local access requires dev, loopback server.address and no forwarded-header rewriting");
    }
  }

  /** True only for direct local requests; proxy headers cannot expand local access. */
  public boolean local(HttpServletRequest request) {
    return admin.isLocalAccessEnabled() && LOOPBACK.contains(request.getRemoteAddr())
        && LOOPBACK.contains(request.getLocalAddr()) && isLocalHost(request.getServerName())
        && request.getHeader("Forwarded") == null && request.getHeader("X-Forwarded-For") == null
        && request.getHeader("X-Forwarded-Host") == null && request.getHeader("X-Forwarded-Proto") == null
        && browserOriginAllowed(request);
  }

  /** Reject cross-site browser requests, including login CSRF and local DNS rebinding. */
  public boolean browserOriginAllowed(HttpServletRequest request) {
    if ("cross-site".equalsIgnoreCase(request.getHeader("Sec-Fetch-Site"))) return false;
    String origin = request.getHeader("Origin");
    if (origin == null) return true;
    try {
      URI uri = URI.create(origin);
      return Set.of("http", "https").contains(uri.getScheme()) && uri.getHost() != null
          && uri.getHost().equalsIgnoreCase(request.getServerName())
          && uri.getUserInfo() == null && (uri.getPath() == null || uri.getPath().isEmpty());
    } catch (IllegalArgumentException error) {
      return false;
    }
  }

  private boolean isLocalHost(String host) {
    return "localhost".equalsIgnoreCase(host) || LOOPBACK.contains(host)
        || "[::1]".equals(host);
  }

  /** Authenticate once, rotate the session identifier, and retain only credential digests. */
  public Map<String, Object> login(String adminToken, String approvalToken, HttpServletRequest request) {
    if (!StringUtils.hasText(admin.getToken())) {
      throw new ApiProblemException(503, "ADMIN_TOKEN_NOT_CONFIGURED", "服务端尚未配置管理令牌，请先完成启动配置。");
    }
    if (!matches(admin.getToken(), adminToken)) {
      throw new ApiProblemException(403, "ADMIN_TOKEN_INVALID", "管理令牌不正确，请使用当前后端的控制台令牌。");
    }
    if (StringUtils.hasText(approvalToken) && !matches(mcp.getApprovalToken(), approvalToken)) {
      throw new ApiProblemException(403, "MCP_APPROVAL_TOKEN_INVALID", "MCP 审批令牌不正确；可以留空，稍后再连接工具权限。");
    }
    HttpSession old = request.getSession(false);
    if (old != null) old.invalidate();
    HttpSession session = request.getSession(true);
    session.setMaxInactiveInterval(1800);
    session.setAttribute(ADMIN, fingerprint(admin.getToken()));
    // A single credential is enough when the operator deliberately configured both tokens equally.
    String approval = StringUtils.hasText(approvalToken) ? approvalToken : adminToken;
    if (matches(mcp.getApprovalToken(), approval)) session.setAttribute(APPROVAL, fingerprint(approval));
    session.setAttribute(CSRF, UUID.randomUUID().toString());
    return describe(request);
  }

  /** A rotated or removed server token invalidates its former browser authority. */
  public boolean authenticated(HttpServletRequest request, boolean approval) {
    if (local(request)) return true;
    HttpSession session = request.getSession(false);
    if (session == null || !StringUtils.hasText(admin.getToken())
        || !fingerprint(admin.getToken()).equals(session.getAttribute(ADMIN))) return false;
    return !approval || (StringUtils.hasText(mcp.getApprovalToken())
        && fingerprint(mcp.getApprovalToken()).equals(session.getAttribute(APPROVAL)));
  }

  /** Public bootstrap returns only capability status; CSRF is returned only to an authenticated session. */
  public Map<String, Object> describe(HttpServletRequest request) {
    boolean access = authenticated(request, false);
    String csrf = "";
    if (access) {
      HttpSession session = request.getSession(true);
      if (session.getAttribute(CSRF) == null) session.setAttribute(CSRF, UUID.randomUUID().toString());
      csrf = (String) session.getAttribute(CSRF);
    }
    return Map.of("mode", local(request) ? "local" : "token", "authenticated", access,
        "approvalAuthenticated", access && authenticated(request, true), "mcpEnabled", mcp.isEnabled(),
        "csrfToken", csrf);
  }

  /** Verify a browser mutation token without modifying its session. */
  public boolean validCsrf(HttpServletRequest request) {
    HttpSession session = request.getSession(false);
    return session != null && matches((String) session.getAttribute(CSRF), request.getHeader("X-PersonaOS-CSRF"));
  }

  /** Legacy API clients still authenticate explicitly with their existing headers. */
  public boolean hasDirectCredential(HttpServletRequest request) {
    return org.springframework.web.util.UrlPathHelper.defaultInstance.getPathWithinApplication(request).startsWith("/api/mcp/")
        ? matches(mcp.getApprovalToken(), request.getHeader("X-PersonaOS-Approval-Token"))
        : matches(admin.getToken(), request.getHeader(AdminHttpGuard.HEADER));
  }

  /** Read the authority attached by ConsoleSessionFilter after its origin/CSRF checks. */
  public static boolean requestAuthorized(boolean approval) {
    if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) return false;
    return requestAuthorized(attributes.getRequest(), approval);
  }

  /** Filter callers use their explicit request before MVC has installed its request context. */
  public static boolean requestAuthorized(HttpServletRequest request, boolean approval) {
    return Boolean.TRUE.equals(request.getAttribute(approval ? APPROVAL_REQUEST : ADMIN_REQUEST));
  }

  private static boolean matches(String expected, String actual) {
    return StringUtils.hasText(expected) && actual != null
        && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
  }

  private static String fingerprint(String value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
