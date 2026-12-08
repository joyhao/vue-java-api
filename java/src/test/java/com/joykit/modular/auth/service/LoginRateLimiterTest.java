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
import java.util.List;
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

    private static final String IP = "10.0.0.1";
    private static final String FAIL_KEY = "joykit:auth:rl:fail:alice:10.0.0.1";
    private static final String ACCOUNT_FAIL_KEY = "joykit:auth:rl:fail-all:alice";
    private static final String LOGIN_IP_KEY = "joykit:auth:rl:login-ip:10.0.0.1";
    private static final String LOGIN_IP_FAILURE_KEY = "joykit:auth:rl:login-ip-fail:10.0.0.1";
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
        verify(redis).execute(ArgumentMatchers.<RedisScript<Long>>any(), eq(List.of(key)), eq(String.valueOf(seconds)));
    }

    /** 断言没有执行过任何计数脚本 */
    private void verifyNothingCounted() {
        verify(redis, never()).execute(any(), anyList(), any());
    }

    @Test
    void accountIsLockedAfterThresholdFailures() {
        when(ops.get(FAIL_KEY)).thenReturn(String.valueOf(LoginRateLimiter.FAIL_LOCK_THRESHOLD));

        var failure = assertThrows(BusinessException.class,
                () -> limiter.checkLoginAllowed(IP, "Alice"));

        assertEquals(BusinessException.Kind.RATE_LIMITED, failure.kind());
        // 已锁定的账号不需要再数 IP 尝试
        verifyNothingCounted();
    }

    @Test
    void lockCannotBeBypassedWithWhitespaceOrCaseVariants() {
        when(ops.get(FAIL_KEY)).thenReturn(String.valueOf(LoginRateLimiter.FAIL_LOCK_THRESHOLD));

        // " Alice\t" 登录的是 alice，必须命中同一个失败计数
        var failure = assertThrows(BusinessException.class,
                () -> limiter.checkLoginAllowed(IP, " Alice\t"));

        assertEquals(BusinessException.Kind.RATE_LIMITED, failure.kind());
    }

    @Test
    void lockOnlyAppliesToTheIpThatFailed() {
        when(ops.get(FAIL_KEY)).thenReturn(String.valueOf(LoginRateLimiter.FAIL_LOCK_THRESHOLD));
        counterReturns(1L);

        // 同一个账号换一个 IP 登录不受影响：别的来源一直输错，不会把账号主人也锁在外面
        assertDoesNotThrow(() -> limiter.checkLoginAllowed("10.0.0.2", "alice"));

        verifyCounted("joykit:auth:rl:login-ip:10.0.0.2", LoginRateLimiter.LOGIN_IP_WINDOW.toSeconds());
    }

    @Test
    void accountIsLockedAfterFailuresFromManyIps() {
        when(ops.get(ACCOUNT_FAIL_KEY)).thenReturn(String.valueOf(LoginRateLimiter.ACCOUNT_FAIL_LOCK_THRESHOLD));

        // 多个 IP 一起失败、总数达到更高的阈值：整个账号锁定，换 IP 也进不来
        var failure = assertThrows(BusinessException.class,
                () -> limiter.checkLoginAllowed("10.0.0.9", "alice"));

        assertEquals(BusinessException.Kind.RATE_LIMITED, failure.kind());
        verifyNothingCounted();
    }

    @Test
    void ipWindowBlocksExcessAttempts() {
        counterReturns(LoginRateLimiter.LOGIN_IP_LIMIT + 1);

        var failure = assertThrows(BusinessException.class,
                () -> limiter.checkLoginAllowed(IP, "alice"));

        assertEquals(BusinessException.Kind.RATE_LIMITED, failure.kind());
    }

    @Test
    void ipFailureWindowBlocksExcessFailures() {
        when(ops.get(LOGIN_IP_FAILURE_KEY)).thenReturn(String.valueOf(LoginRateLimiter.LOGIN_IP_FAILURE_LIMIT));

        var failure = assertThrows(BusinessException.class,
                () -> limiter.checkLoginAllowed(IP, "alice"));

        assertEquals(BusinessException.Kind.RATE_LIMITED, failure.kind());
        // 失败已经超限：不再计数，也不会走到密码校验
        verifyNothingCounted();
    }

    @Test
    void underLimitsIsAllowedAndCountingCarriesExpiry() {
        when(ops.get(FAIL_KEY)).thenReturn("4");
        when(ops.get(ACCOUNT_FAIL_KEY)).thenReturn(String.valueOf(LoginRateLimiter.ACCOUNT_FAIL_LOCK_THRESHOLD - 1));
        when(ops.get(LOGIN_IP_FAILURE_KEY)).thenReturn(String.valueOf(LoginRateLimiter.LOGIN_IP_FAILURE_LIMIT - 1));
        counterReturns(1L);

        assertDoesNotThrow(() -> limiter.checkLoginAllowed(IP, "alice"));

        // 计数和过期时间在同一个脚本里下发，不存在只计数不过期的中间状态
        verifyCounted(LOGIN_IP_KEY, LoginRateLimiter.LOGIN_IP_WINDOW.toSeconds());
    }

    @Test
    void redisDowntimeFailsOpenInsteadOfBlockingLogin() {
        when(ops.get(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        when(redis.execute(any(), anyList(), any())).thenThrow(new RedisConnectionFailureException("down"));

        assertDoesNotThrow(() -> limiter.checkLoginAllowed(IP, "alice"));
        assertDoesNotThrow(() -> limiter.recordLoginFailure(IP, "alice"));
        assertDoesNotThrow(() -> limiter.recordLoginSuccess(IP, "alice"));
        assertDoesNotThrow(() -> limiter.checkRegisterAllowed(IP));
    }

    @Test
    void failureCountingAndSuccessReset() {
        counterReturns(1L);

        limiter.recordLoginFailure(IP, " Alice ");

        verifyCounted(FAIL_KEY, LoginRateLimiter.FAIL_LOCK_WINDOW.toSeconds());
        verifyCounted(ACCOUNT_FAIL_KEY, LoginRateLimiter.FAIL_LOCK_WINDOW.toSeconds());
        verifyCounted(LOGIN_IP_FAILURE_KEY, LoginRateLimiter.LOGIN_IP_WINDOW.toSeconds());

        limiter.recordLoginSuccess(IP, "ALICE");

        // 账号的失败计数（当前 IP 和全局）清零
        verify(redis).delete(List.of(FAIL_KEY, ACCOUNT_FAIL_KEY));
    }

    @Test
    void successfulLoginLeavesIpCountersAlone() {
        limiter.recordLoginSuccess(IP, "alice");

        // IP 的尝试次数统计的是 PBKDF2 开销，登录成功也不回退；也不给 IP 记失败
        verifyNothingCounted();
        verify(redis, never()).delete(List.of(LOGIN_IP_KEY));
        verify(redis, never()).delete(List.of(LOGIN_IP_FAILURE_KEY));
    }

    @Test
    void registerIsBlockedAfterIpLimit() {
        counterReturns(LoginRateLimiter.REGISTER_IP_LIMIT + 1);

        var failure = assertThrows(BusinessException.class, () -> limiter.checkRegisterAllowed(IP));

        assertEquals(BusinessException.Kind.RATE_LIMITED, failure.kind());
        verifyCounted(REGISTER_IP_KEY, LoginRateLimiter.REGISTER_IP_WINDOW.toSeconds());
    }

    @Test
    void garbageCounterValueDoesNotExplode() {
        when(ops.get(FAIL_KEY)).thenReturn("not-a-number");
        counterReturns(1L);

        assertDoesNotThrow(() -> limiter.checkLoginAllowed(IP, "alice"));
    }
}
