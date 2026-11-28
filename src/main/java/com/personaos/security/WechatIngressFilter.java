package com.personaos.security;

import com.personaos.config.PersonaProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** 在消息解析和内容安全切面之前认证微信网关，身份字段不能替代传输认证。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class WechatIngressFilter extends OncePerRequestFilter {
    /** 网关专用认证头，不与管理员令牌混用。 */
    public static final String HEADER = "X-PersonaOS-Gateway-Token";
    private final PersonaProperties properties;

    /** {@inheritDoc} 健康检查公开，微信业务请求必须认证。 */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // 与 Spring MVC 一样先解码并去除分号路径参数；不能直接匹配原始 URI。
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        return !(path.equals("/api/wechat") || path.startsWith("/api/wechat/"))
                || path.equals("/api/wechat/health");
    }

    /** {@inheritDoc} 未配置时返回 503；无效凭据返回 403，不进入消息安全切面。 */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                  FilterChain chain) throws ServletException, IOException {
        String expected = properties.getWechat().getInboundToken();
        String actual = request.getHeader(HEADER);
        if (!StringUtils.hasText(expected)) {
            response.sendError(503, "Wechat gateway authentication is not configured");
            return;
        }
        if (actual == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8))) {
            response.sendError(403, "Invalid gateway token");
            return;
        }
        chain.doFilter(request, response);
    }
}
