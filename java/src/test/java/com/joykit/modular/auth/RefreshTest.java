package com.joykit.modular.auth;

import com.joykit.modular.auth.mapper.AuthMapper;
import com.joykit.modular.auth.mapping.AuthMapping;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.auth.service.JwtTokens;
import com.joykit.modular.auth.service.RedisSessions;
import com.joykit.modular.auth.service.impl.AuthServiceImpl;
import com.joykit.modular.auth.service.impl.TestTransactions;
import com.joykit.modular.user.mapper.UserMapper;
import com.joykit.modular.user.po.UserPO;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RefreshTest {
    private JwtTokens codec() {
        return new JwtTokens(Base64.getEncoder().encodeToString(new byte[32]));
    }
    private final AuthService.Identity identity = new AuthService.Identity(1, "test", "Test", "WEB");

    @Test
    void refreshRetainsAbsoluteDeadline() {
        var mapper = mock(AuthMapper.class);
        var jwt = codec();
        var sessions = mock(com.joykit.modular.auth.service.RedisSessions.class);
        var service = new AuthServiceImpl(mapper, mock(com.joykit.modular.auth.mapper.UserAccountMapper.class), mock(UserMapper.class), new AuthMapping(), jwt, sessions, TestTransactions.local());
        Instant deadline = Instant.now().plusSeconds(600).truncatedTo(ChronoUnit.SECONDS);
        UserPO user = new UserPO();
        user.setId(1L); user.setAccount("test"); user.setName("Test");
        when(mapper.findEnabledUser(1)).thenReturn(user);
        String token = jwt.issue(identity, "refresh", deadline);
        when(sessions.rotate(any(), anyString(), eq(token), anyString()))
                .thenReturn(RedisSessions.Rotation.ROTATED, RedisSessions.Rotation.NOT_FOUND);
        var result = service.refresh(token);
        assertNotNull(result);
        assertEquals(deadline, result.refreshTokenExpiresAt());
        assertEquals(deadline, result.accessTokenExpiresAt());
        assertNotNull(jwt.verify(result.accessToken(), "access"));
        assertNull(service.refresh(token));
    }

    @Test
    void replayedRefreshTokenEndsTheSession() {
        var mapper = mock(AuthMapper.class);
        var jwt = codec();
        var sessions = mock(RedisSessions.class);
        var service = new AuthServiceImpl(mapper, mock(com.joykit.modular.auth.mapper.UserAccountMapper.class), mock(UserMapper.class), new AuthMapping(), jwt, sessions, TestTransactions.local());
        String token = jwt.issue(identity, "refresh", Instant.now().plusSeconds(600));
        when(mapper.findEnabledUser(1)).thenReturn(storedUser());
        // 脚本在检测到重放时已经删掉了会话，服务层只需拒绝、不能再发新凭证
        when(sessions.rotate(any(), anyString(), eq(token), anyString())).thenReturn(RedisSessions.Rotation.REPLAYED);

        assertNull(service.refresh(token));
        verify(sessions, never()).start(any(), anyString(), anyString(), any());
    }

    @Test
    void refreshDoesNotDegradeWhenRedisIsDown() {
        var mapper = mock(AuthMapper.class);
        var jwt = codec();
        var sessions = mock(RedisSessions.class);
        var service = new AuthServiceImpl(mapper, mock(com.joykit.modular.auth.mapper.UserAccountMapper.class), mock(UserMapper.class), new AuthMapping(), jwt, sessions, TestTransactions.local());
        String token = jwt.issue(identity, "refresh", Instant.now().plusSeconds(600));
        when(mapper.findEnabledUser(1)).thenReturn(storedUser());
        // 刷新必须写 Redis：无法降级，否则旧凭证得不到轮换
        when(sessions.rotate(any(), anyString(), eq(token), anyString()))
                .thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("down"));

        assertThrows(org.springframework.dao.DataAccessException.class, () -> service.refresh(token));
    }

    @Test
    void rejectsExpiredTamperedAndWrongPurposeTokens() {
        var jwt = codec();
        String access = jwt.issue(identity, "access", Instant.now().plusSeconds(600));
        assertNotNull(jwt.verify(access, "access"));
        assertNull(jwt.verify(access, "refresh"));
        assertNull(jwt.verify(access.substring(0, access.lastIndexOf('.') + 1) + "invalid", "access"));
        assertNull(jwt.verify(jwt.issue(identity, "refresh", Instant.now().minusSeconds(1)), "refresh"));
        byte[] other = new byte[32]; other[0] = 1;
        assertNull(new JwtTokens(Base64.getEncoder().encodeToString(other)).verify(access, "access"));
    }

    @Test
    void rolesRoundTripThroughTokensAndRefreshReadsCurrentRoles() {
        var mapper = mock(AuthMapper.class);
        var jwt = codec();
        var sessions = mock(com.joykit.modular.auth.service.RedisSessions.class);
        var service = new AuthServiceImpl(mapper, mock(com.joykit.modular.auth.mapper.UserAccountMapper.class), mock(UserMapper.class), new AuthMapping(), jwt, sessions, TestTransactions.local());
        var issued = new AuthService.Identity(1, "test", "Test", "WEB", java.util.Set.of("admin", "ops"));
        String access = jwt.issue(issued, "access", Instant.now().plusSeconds(600));
        // 角色写在令牌里：校验后必须原样取回，鉴权才能不查库
        assertEquals(java.util.Set.of("admin", "ops"), jwt.verify(access, "access").user().roles());
        assertEquals(java.util.Set.of(), jwt.verify(jwt.issue(identity, "access", Instant.now().plusSeconds(600)), "access")
                .user().roles());

        // 刷新时重新读角色：管理员改了用户的角色后，新令牌带的是新角色
        String refresh = jwt.issue(identity, "refresh", Instant.now().plusSeconds(600));
        when(mapper.findEnabledUser(1)).thenReturn(storedUser());
        when(mapper.selectRoleCodes(1)).thenReturn(java.util.List.of("ops", "viewer"));
        when(sessions.rotate(any(), anyString(), eq(refresh), anyString()))
                .thenReturn(RedisSessions.Rotation.ROTATED);
        var result = service.refresh(refresh);

        assertEquals(java.util.Set.of("ops", "viewer"), jwt.verify(result.accessToken(), "access").user().roles());
    }

    @Test
    void accessTokenWithoutSessionIdIsRejected() {
        var jwt = codec();
        // sid 为空直接拒绝，而不是得到一份没有会话、无法吊销的身份
        assertNull(jwt.verify(jwt.issue(identity, "access", Instant.now().plusSeconds(600), ""), "access"));
    }

    private static UserPO storedUser() {
        UserPO user = new UserPO();
        user.setId(1L);
        user.setAccount("test");
        user.setName("Test");
        return user;
    }

    @Test
    void accessVerificationDoesNotReadDatabase() {
        var mapper = mock(AuthMapper.class);
        var jwt = codec();
        var sessions = mock(com.joykit.modular.auth.service.RedisSessions.class);
        var service = new AuthServiceImpl(mapper, mock(com.joykit.modular.auth.mapper.UserAccountMapper.class), mock(UserMapper.class), new AuthMapping(), jwt, sessions, TestTransactions.local());
        String access = jwt.issue(identity, "access", Instant.now().plusSeconds(600));
        when(sessions.active(eq(identity), anyString())).thenReturn(true, false);
        assertEquals(identity, service.authenticate(access));
        service.logout(access);
        verify(sessions).revoke(eq(identity), anyString());
        assertNull(service.authenticate(access));
        verifyNoInteractions(mapper);
    }

    @Test
    void revokingAUserRemovesEveryClientSession() {
        var sessions = mock(com.joykit.modular.auth.service.RedisSessions.class);
        var service = new AuthServiceImpl(mock(AuthMapper.class), mock(com.joykit.modular.auth.mapper.UserAccountMapper.class), mock(UserMapper.class), new AuthMapping(), codec(), sessions, TestTransactions.local());

        service.revokeSessions(1);

        verify(sessions).revokeAll(1L);
    }

    @Test
    void revokeAllDeletesWebAndAppKeys() {
        var redis = mock(org.springframework.data.redis.core.StringRedisTemplate.class);

        new RedisSessions(redis).revokeAll(7);

        verify(redis).delete(java.util.List.of("joykit:auth:session:7:WEB", "joykit:auth:session:7:APP"));
    }
}
