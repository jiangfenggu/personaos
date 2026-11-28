package com.personaos.security;

import com.personaos.config.PersonaProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import jakarta.servlet.FilterChain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/** 认证在消息解析前执行，伪造 fromId 不能绕过网关凭据。 */
class WechatIngressFilterTest {
    @Test
    void rejectsUnconfiguredAndIncorrectCredentials() throws Exception {
        PersonaProperties properties = new PersonaProperties();
        WechatIngressFilter filter = new WechatIngressFilter(properties);
        FilterChain chain = mock(FilterChain.class);
        var request = new MockHttpServletRequest("POST", "/api/wechat/message");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        assertEquals(503, response.getStatus());
        properties.getWechat().setInboundToken("secret");
        response = new MockHttpServletResponse();
        request.addHeader(WechatIngressFilter.HEADER, "wrong");
        filter.doFilter(request, response, chain);
        assertEquals(403, response.getStatus());
        verifyNoInteractions(chain);
    }

    @Test
    void validTokenPassesToExistingSecurityChain() throws Exception {
        PersonaProperties properties = new PersonaProperties();
        properties.getWechat().setInboundToken("secret");
        var request = new MockHttpServletRequest("POST", "/api/wechat/message");
        request.addHeader(WechatIngressFilter.HEADER, "secret");
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        new WechatIngressFilter(properties).doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
    }

    @Test
    void encodedOrMatrixPathsCannotBypassAuthentication() throws Exception {
        PersonaProperties properties = new PersonaProperties();
        properties.getWechat().setInboundToken("secret");
        FilterChain chain = mock(FilterChain.class);
        var filter = new WechatIngressFilter(properties);
        for (String path : new String[]{"/api/wechat;param=1/message", "/%61pi/wechat/message"}) {
            var request = new MockHttpServletRequest("POST", path);
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            assertEquals(403, response.getStatus());
        }
        verifyNoInteractions(chain);
    }
}
