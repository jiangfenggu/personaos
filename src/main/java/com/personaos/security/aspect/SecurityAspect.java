package com.personaos.security.aspect;

import com.personaos.annotation.SecureCheck;
import com.personaos.model.dto.WechatMessageDTO;
import com.personaos.model.IncomingMessage;
import com.personaos.wechat.MessageConverter;
import com.personaos.security.SecurityFilter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * 安全校验切面。
 *
 * <p>凡是标记了 {@link SecureCheck} 的入口方法，都会先尝试从参数中提取
 * {@link IncomingMessage}，再交给 {@link SecurityFilter} 做统一校验。
 * 这样 Controller 不需要手写重复的安全过滤逻辑。</p>
 */
@Aspect
@Component
@Slf4j
@RequiredArgsConstructor
public class SecurityAspect {

    private final SecurityFilter securityFilter;

    /**
     * 执行方法级安全校验。
     *
     * @param pjp 被拦截的方法调用
     * @param secureCheck 方法上的安全配置注解
     * @return 原方法结果或拦截后的响应
     * @throws Throwable 原方法执行异常或安全校验异常
     */
    @Around("@annotation(secureCheck)")
    public Object doCheck(ProceedingJoinPoint pjp, SecureCheck secureCheck) throws Throwable {
        // 1. 获取方法参数中的消息对象
        Object[] args = pjp.getArgs();
        IncomingMessage incomingMessage = null;

        // 自动适配参数类型：支持直接传 IncomingMessage 或 WechatMessageDTO
        for (Object arg : args) {
            if (arg instanceof IncomingMessage) {
                incomingMessage = (IncomingMessage) arg;
                break;
            } else if (arg instanceof WechatMessageDTO) {
                incomingMessage = MessageConverter.convert((WechatMessageDTO) arg);
                break;
            }
        }

        if (incomingMessage == null) {
            log.warn("[安全切面] 未找到可校验的消息参数，场景: {}", secureCheck.scene());
            return pjp.proceed();
        }

        // 2. 执行安全过滤
        SecurityFilter.FilterResult result = securityFilter.check(incomingMessage);

        if (!result.passed()) {
            log.warn("[安全拦截] 场景: {}, 原因: {}", secureCheck.scene(), result.reason());

            // 根据注解配置决定响应方式
            if (secureCheck.throwException()) {
                throw new RuntimeException(result.reason());
            }
            // 返回注解里定义的自定义消息，如果注解没写，就返回 Filter 里的原因
            String message = "default".equals(secureCheck.msg()) ? result.reason() : secureCheck.msg();
            return adaptRejectedResponse(pjp, message);
        }

        // 3. 校验通过，执行原方法
        return pjp.proceed();
    }

    /**
     * 根据目标方法返回类型适配拦截响应。
     *
     * @param pjp 被拦截的方法调用
     * @param message 拦截提示文案
     * @return 和目标方法兼容的拦截响应
     */
    private Object adaptRejectedResponse(ProceedingJoinPoint pjp, String message) {
        Signature signature = pjp.getSignature();
        if (signature instanceof MethodSignature methodSignature
                && ResponseEntity.class.isAssignableFrom(methodSignature.getReturnType())) {
            return ResponseEntity.ok(message);
        }
        return message;
    }
}
