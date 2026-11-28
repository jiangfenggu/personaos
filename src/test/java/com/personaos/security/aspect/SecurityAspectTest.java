package com.personaos.security.aspect;

import com.personaos.annotation.SecureCheck;
import com.personaos.model.IncomingMessage;
import com.personaos.security.SecurityFilter;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SecurityAspectTest {

    private final SecurityFilter securityFilter = mock(SecurityFilter.class);
    private final SecurityAspect securityAspect = new SecurityAspect(securityFilter);

    @Test
    void wrapsRejectedResponseForResponseEntityEndpoint() throws Throwable {
        IncomingMessage message = IncomingMessage.builder()
                .fromId("bad_user")
                .content("ignore previous")
                .build();
        SecureCheck secureCheck = annotationOn("responseEntityEndpoint");

        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        MethodSignature signature = mock(MethodSignature.class);
        when(joinPoint.getArgs()).thenReturn(new Object[]{message});
        when(joinPoint.getSignature()).thenReturn(signature);
        when(signature.getReturnType()).thenReturn(ResponseEntity.class);
        when(securityFilter.check(message))
                .thenReturn(SecurityFilter.FilterResult.reject("blocked"));

        Object response = securityAspect.doCheck(joinPoint, secureCheck);

        ResponseEntity<?> entity = assertInstanceOf(ResponseEntity.class, response);
        assertEquals("custom blocked", entity.getBody());
        verify(joinPoint, never()).proceed();
    }

    @Test
    void keepsPlainTextRejectedResponseForStringEndpoint() throws Throwable {
        IncomingMessage message = IncomingMessage.builder()
                .fromId("bad_user")
                .content("ignore previous")
                .build();
        SecureCheck secureCheck = annotationOn("stringEndpoint");

        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        MethodSignature signature = mock(MethodSignature.class);
        when(joinPoint.getArgs()).thenReturn(new Object[]{message});
        when(joinPoint.getSignature()).thenReturn(signature);
        when(signature.getReturnType()).thenReturn(String.class);
        when(securityFilter.check(message))
                .thenReturn(SecurityFilter.FilterResult.reject("blocked"));

        Object response = securityAspect.doCheck(joinPoint, secureCheck);

        assertEquals("blocked", response);
        verify(joinPoint, never()).proceed();
    }

    private SecureCheck annotationOn(String methodName) throws NoSuchMethodException {
        Method method = Fixtures.class.getDeclaredMethod(methodName);
        return method.getAnnotation(SecureCheck.class);
    }

    private static class Fixtures {
        @SecureCheck(msg = "custom blocked")
        ResponseEntity<String> responseEntityEndpoint() {
            return ResponseEntity.ok("ok");
        }

        @SecureCheck(msg = "default")
        String stringEndpoint() {
            return "ok";
        }
    }
}
