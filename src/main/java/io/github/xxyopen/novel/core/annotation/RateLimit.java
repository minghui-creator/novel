package io.github.xxyopen.novel.core.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 限流注解（Redis + Lua 滑动窗口）
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface RateLimit {

    /**
     * 限流 key 的前缀，用来区分不同接口，比如 "search"
     */
    String prefix() default "api";

    /**
     * 窗口大小（秒）
     */
    long windowSeconds() default 1;

    /**
     * 窗口内允许通过的最大请求数
     */
    int limit() default 10;
}
