package io.github.xxyopen.novel.core.aspect;

import io.github.xxyopen.novel.core.annotation.RateLimit;
import io.github.xxyopen.novel.core.auth.UserHolder;
import io.github.xxyopen.novel.core.common.constant.ErrorCodeEnum;
import io.github.xxyopen.novel.core.common.exception.BusinessException;
import io.github.xxyopen.novel.core.common.util.IpUtils;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 限流切面：拦截贴了 @RateLimit 的方法，用 Redis + Lua 滑动窗口限流
 */
@Aspect
@Component
@RequiredArgsConstructor
public class RateLimitAspect {

    private final StringRedisTemplate stringRedisTemplate;

    /** Lua 脚本对象，启动时加载一次 */
    private static final DefaultRedisScript<Long> SCRIPT = new DefaultRedisScript<>();

    static {
        SCRIPT.setLocation(new ClassPathResource("lua/rate_limit.lua"));
        SCRIPT.setResultType(Long.class);
    }

    @Around("@annotation(io.github.xxyopen.novel.core.annotation.RateLimit)")
    @SneakyThrows
    public Object doAround(ProceedingJoinPoint joinPoint) {
        MethodSignature methodSignature = (MethodSignature) joinPoint.getSignature();
        Method targetMethod = methodSignature.getMethod();
        RateLimit rateLimit = targetMethod.getAnnotation(RateLimit.class);

        // 限流 key：novel:rate:接口前缀:用户id或IP
        String limitKey = "novel:rate:" + rateLimit.prefix() + ":" + currentClientId();
        long windowMs = rateLimit.windowSeconds() * 1000;
        long now = System.currentTimeMillis();
        String member = now + "-" + UUID.randomUUID();

        // 执行 Lua：KEYS[1]=limitKey；ARGV=now, windowMs, limit, member
        Long result = stringRedisTemplate.execute(SCRIPT,
            Collections.singletonList(limitKey),
            String.valueOf(now),
            String.valueOf(windowMs),
            String.valueOf(rateLimit.limit()),
            member);

        // 返回 0 表示窗口内次数已满 → 拒绝；返回 1 → 放行
        if (result == null || result == 0L) {
            throw new BusinessException(ErrorCodeEnum.RATE_LIMIT);
        }
        return joinPoint.proceed();
    }

    /**
     * 限流对象：登录用户用 userId，未登录用 IP
     */
    private String currentClientId() {
        Long userId = UserHolder.getUserId();
        if (userId != null) {
            return "u" + userId;
        }
        ServletRequestAttributes attrs =
            (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return "unknown";
        }
        HttpServletRequest request = attrs.getRequest();
        return "ip" + IpUtils.getRealIp(request);
    }
}
