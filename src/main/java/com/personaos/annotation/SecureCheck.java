package com.personaos.annotation;

import java.lang.annotation.*;

/**
 * 方法级安全检查注解。
 *
 * <p>由安全切面拦截带有该注解的方法：按业务场景执行校验。校验失败时默认返回提示文本，
 * 也可配置为直接抛出异常。适用于需要统一门禁的控制器或服务入口。</p>
 *
 * @author PersonaOS contributors
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface SecureCheck {
    /**
     * 业务场景名称，用于日志区分。
     *
     * @return 场景标识
     */
    String scene() default "default";

    /**
     * 当校验失败时，是否抛出异常（默认不抛出，直接返回错误文本）。
     *
     * @return {@code true} 时抛出异常
     */
    boolean throwException() default false;

    /**
     * 自定义拦截后的提示语。
     *
     * @return 提示文本
     */
    String msg() default "系统：安全检查未通过";
}
