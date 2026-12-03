package com.joykit.modular.auth.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.joykit.modular.auth.mapper.AuthMapper;
import com.joykit.modular.auth.mapper.UserAccountMapper;
import com.joykit.modular.auth.mapping.AuthMapping;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.auth.service.JwtTokens;
import com.joykit.modular.auth.service.RedisSessions;
import com.joykit.modular.user.mapper.UserMapper;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;

class AuthDegradeTest {
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String SID = "sid-1";
    private final RedisSessions sessions = mock(RedisSessions.class);
    private final JwtTokens codec = new JwtTokens(KEY);
    private final AuthServiceImpl service = new AuthServiceImpl(mock(AuthMapper.class), mock(UserAccountMapper.class),
            mock(UserMapper.class), new AuthMapping(), new JwtTokens(KEY), sessions, TestTransactions.local());
    private final AuthService.Identity identity = new AuthService.Identity(1, "alice", "Alice", "WEB");
    private final String token;

    AuthDegradeTest() {
        token = codec.issue(identity, "access", Instant.now().plusSeconds(1800), SID);
    }

    /** 把降级截止时刻拨回过去，模拟窗口已过 */
    private void expireDegradeWindow() {
        try {
            var field = AuthServiceImpl.class.getDeclaredField("redisDownUntil");
            field.setAccessible(true);
            field.set(service, Instant.EPOCH);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Test
    void redisFailureDegradesToTokenOnlyCheck() {
        when(sessions.active(eq(identity), anyString())).thenThrow(new RedisConnectionFailureException("down"));

        // Redis 挂了：凭证有效就放行
        assertEquals(identity, service.authenticate(token));
        assertEquals(identity, service.authenticate(token));
        // 第二次没有再访问 Redis：熔断窗口内直接放行，不会每个请求都等一次超时
        verify(sessions, times(1)).active(eq(identity), anyString());
    }

    @Test
    void sessionCheckResumesAfterDegradeWindow() {
        when(sessions.active(eq(identity), anyString())).thenThrow(new RedisConnectionFailureException("down"));
        assertEquals(identity, service.authenticate(token));

        expireDegradeWindow();
        when(sessions.active(eq(identity), anyString())).thenReturn(false);

        // Redis 恢复后重新检查会话，不能一直停在降级状态
        assertNull(service.authenticate(token));
        verify(sessions, times(2)).active(eq(identity), anyString());
    }

    @Test
    void revocationIsHonouredOnceRedisIsBack() {
        when(sessions.active(eq(identity), anyString())).thenThrow(new RedisConnectionFailureException("down"));
        assertEquals(identity, service.authenticate(token));

        expireDegradeWindow();
        when(sessions.active(eq(identity), anyString())).thenReturn(true);
        assertEquals(identity, service.authenticate(token));
        when(sessions.active(eq(identity), anyString())).thenReturn(false);
        assertNull(service.authenticate(token));
    }

    @Test
    void logoutDuringOutageIsStillRejectedWhileDegraded() {
        when(sessions.active(eq(identity), anyString())).thenThrow(new RedisConnectionFailureException("down"));
        doThrow(new RedisConnectionFailureException("down")).when(sessions).revoke(any(), anyString());

        service.logout(token);

        // 降级只对“仍在登录”的会话放行，本机已登出的会话照常拒绝
        assertNull(service.authenticate(token));
    }

    @Test
    void logoutDuringOutageCannotBeUndoneByRefreshAndIsReplayedOnceRedisIsBack() {
        when(sessions.active(eq(identity), anyString())).thenThrow(new RedisConnectionFailureException("down"));
        doThrow(new RedisConnectionFailureException("down")).when(sessions).revoke(any(), anyString());
        assertEquals(identity, service.authenticate(token));
        service.logout(token);

        // Redis 里的会话其实还在：刷新必须认本机名单，否则等于用刷新令牌把登出撤销了
        String refresh = codec.issue(identity, "refresh", Instant.now().plusSeconds(600), SID);
        assertNull(service.refresh(refresh));
        verify(sessions, never()).rotate(any(), anyString(), anyString(), anyString());

        // Redis 恢复后：被登出的凭证在本机名单这一步就被拒绝，不会走得更远
        expireDegradeWindow();
        when(sessions.active(eq(identity), anyString())).thenReturn(true);
        assertNull(service.authenticate(token));
        verify(sessions, times(1)).revoke(eq(identity), eq(SID));

        // 下一个能连上 Redis 的请求把本机记录的吊销补发过去，之后名单清空
        assertEquals(identity, service.authenticate(codec.issue(identity, "access", Instant.now().plusSeconds(1800), "sid-2")));
        verify(sessions, times(2)).revoke(eq(identity), eq(SID));
    }

    @Test
    void logoutReachesRedisWhenItIsHealthy() {
        service.logout(token);

        verify(sessions).revoke(eq(identity), anyString());
    }

    @Test
    void invalidOrMissingTokenIsRejectedWithoutTouchingRedis() {
        assertNull(service.authenticate(null));
        assertNull(service.authenticate("not-a-token"));
        assertNull(service.authenticate(token + "broken"));

        verify(sessions, never()).active(any(), anyString());
    }
}
