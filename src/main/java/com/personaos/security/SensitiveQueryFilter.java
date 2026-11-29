package com.personaos.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import java.io.IOException;

/**
 * 为任务观测、人设、模型和复盘读取统一执行管理认证。
 * <p>复用 AdminHttpGuard 的错误契约；微信入站和 MCP 仍使用各自的独立令牌。
 * 路径解析与 MVC 一致，分号参数和编码不能使请求绕过认证。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
@RequiredArgsConstructor
public class SensitiveQueryFilter extends OncePerRequestFilter {
    private final AdminHttpGuard guard;
    private final ObjectMapper json;

    /** {@inheritDoc} 仅覆盖尚无 Controller 管理门禁的敏感查询路径。 */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        return !(path.equals("/api/tasks") || path.startsWith("/api/tasks/")
                || path.equals("/api/persona/masks") || path.startsWith("/api/persona/masks/")
                || path.equals("/api/ai/providers") || path.startsWith("/api/ai/providers/")
                || path.equals("/api/research/daily") || path.startsWith("/api/research/daily/"));
    }

    /** {@inheritDoc} 未配置返回 503，无效令牌返回 403，认证失败不读取业务数据。 */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        var denied = guard.guard(request.getHeader(AdminHttpGuard.HEADER), request);
        if (denied != null) {
            response.setStatus(denied.getStatusCode().value());
            response.setContentType("application/json;charset=UTF-8");
            json.writeValue(response.getOutputStream(), denied.getBody());
            return;
        }
        chain.doFilter(request, response);
    }
}
