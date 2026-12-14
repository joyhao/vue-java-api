package com.joykit.modular.auth.service.impl;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
    private final String token = codec.issue(identity, "access", Instant.now().plusSeconds(1800), SID);

    @Test
    void authenticationFailsClosedWhenSharedSessionStoreIsUnavailable() {
        when(sessions.active(eq(identity), anyString())).thenThrow(new RedisConnectionFailureException("down"));

        assertThrows(RedisConnectionFailureException.class, () -> service.authenticate(token));
        verify(sessions).active(eq(identity), anyString());
    }

    @Test
    void logoutFailureIsPropagatedInsteadOfKeepingInstanceLocalRevocationState() {
        org.mockito.Mockito.doThrow(new RedisConnectionFailureException("down"))
                .when(sessions).revoke(any(), anyString());

        assertThrows(RedisConnectionFailureException.class, () -> service.logout(token));
        verify(sessions).revoke(eq(identity), eq(SID));
    }

    @Test
    void invalidOrMissingTokenIsRejectedWithoutTouchingRedis() {
        assertNull(service.authenticate(null));
        assertNull(service.authenticate("not-a-token"));
        assertNull(service.authenticate(token + "broken"));

        verify(sessions, never()).active(any(), anyString());
    }
}
