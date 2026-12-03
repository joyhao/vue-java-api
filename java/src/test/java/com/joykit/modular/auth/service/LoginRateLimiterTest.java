package com.joykit.modular.auth.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.joykit.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

class LoginRateLimiterTest {
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> ops = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final LoginRateLimiter limiter = new LoginRateLimiter(redis);

    private static final String FAIL_KEY = "joykit:auth:rl:fail:alice";
    private static final String LOGIN_IP_KEY = "joykit:auth:rl:login-ip:10.0.0.1";
    private static final String REGISTER_IP_KEY = "joykit:auth:rl:register-ip:10.0.0.1";

    @BeforeEach
    void wireRedis() {
        when(redis.opsForValue()).thenReturn(ops);
    }

    /** 计数走 Lua 脚本：让脚本对任意 key 返回指定次数 */
    private void counterReturns(long count) {
        when(redis.execute(ArgumentMatchers.<RedisScript<Long>>any(), anyList(), any())).thenReturn(count);
    }

    /** 断言脚本确实带着指定的 key 和过期秒数执行过 */
    private void verifyCounted(String key, long seconds) {
        verify(redis).execute(ArgumentMatchers.<RedisScript<Long>>any(), eq(java.util.List.of(key)), eq(String.valueOf(seconds)));
    }

    @Test
    void accountIsLockedAfterThresholdFailures() {
        when(ops.get(FAIL_KEY)).thenReturn(String.valueOf(LoginRateLimiter.FAIL_LOCK_THRESHOLD));

        var failure = assertThrows(BusinessException.class,
                () -> limiter.checkLoginAllowed("10.0.0.1", "Alice"));

        assertEquals(BusinessException.Kind.RATE_LIMITED, failure.kind());
        // 已锁定的账号不需要再数 IP 尝试
        verify(redis, never()).execute(any(), anyList(), any());
    }

    @Test
    void lockCannotBeBypassedWithWhitespaceOrCaseVariants() {
        when(ops.get(FAIL_KEY)).thenReturn(String.valueOf(LoginRateLimiter.FAIL_LOCK_THRESHOLD));

        // " Alice\t" 登录的是 alice，必须命中同一个失败计数
        var failure = assertThrows(BusinessException.class,
                () -> limiter.checkLoginAllowed("10.0.0.1", " Alice\t"));

        assertEquals(BusinessException.Kind.RATE_LIMITED, failure.kind());
    }

    @Test
    void ipWindowBlocksExcessAttempts() {
        when(ops.get(FAIL_KEY)).thenReturn(null);
        counterReturns(LoginRateLimiter.LOGIN_IP_LIMIT + 1);

        var failure = assertThrows(BusinessException.class,
                () -> limiter.checkLoginAllowed("10.0.0.1", "alice"));

        assertEquals(BusinessException.Kind.RATE_LIMITED, failure.kind());
    }

    @Test
    void underLimitsIsAllowedAndCountingCarriesExpiry() {
        when(ops.get(FAIL_KEY)).thenReturn("4");
        counterReturns(1L);

        assertDoesNotThrow(() -> limiter.checkLoginAllowed("10.0.0.1", "alice"));

        // 计数和过期时间在同一个脚本里下发，不存在只计数不过期的中间状态
        verifyCounted(LOGIN_IP_KEY, LoginRateLimiter.LOGIN_IP_WINDOW.toSeconds());
    }

    @Test
    void redisDowntimeFailsOpenInsteadOfBlockingLogin() {
        when(ops.get(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        when(redis.execute(any(), anyList(), any())).thenThrow(new RedisConnectionFailureException("down"));

        assertDoesNotThrow(() -> limiter.checkLoginAllowed("10.0.0.1", "alice"));
        assertDoesNotThrow(() -> limiter.recordLoginFailure("alice"));
        assertDoesNotThrow(() -> limiter.recordLoginSuccess("alice"));
        assertDoesNotThrow(() -> limiter.checkRegisterAllowed("10.0.0.1"));
    }

    @Test
    void failureCountingAndSuccessReset() {
        counterReturns(1L);

        limiter.recordLoginFailure(" Alice ");
        verifyCounted(FAIL_KEY, LoginRateLimiter.FAIL_LOCK_WINDOW.toSeconds());

        limiter.recordLoginSuccess("ALICE");
        verify(redis).delete(FAIL_KEY);
    }

    @Test
    void registerIsBlockedAfterIpLimit() {
        counterReturns(LoginRateLimiter.REGISTER_IP_LIMIT + 1);

        var failure = assertThrows(BusinessException.class, () -> limiter.checkRegisterAllowed("10.0.0.1"));

        assertEquals(BusinessException.Kind.RATE_LIMITED, failure.kind());
        verifyCounted(REGISTER_IP_KEY, LoginRateLimiter.REGISTER_IP_WINDOW.toSeconds());
    }

    @Test
    void garbageCounterValueDoesNotExplode() {
        when(ops.get(FAIL_KEY)).thenReturn("not-a-number");
        counterReturns(1L);

        assertDoesNotThrow(() -> limiter.checkLoginAllowed("10.0.0.1", "alice"));
    }
}
