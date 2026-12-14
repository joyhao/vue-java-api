package com.joykit.modular.auth;

import com.joykit.common.constants.ApiConstants;
import com.joykit.common.exception.GlobalExceptionHandler;
import com.joykit.modular.auth.controller.AuthController;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.auth.service.LoginRateLimiter;
import com.joykit.modular.auth.service.PasswordHasher;
import com.joykit.modular.auth.service.impl.TestTransactions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RegisterTest {
    private AuthService service;
    private LoginRateLimiter limiter;
    private MockMvc mvc;
    private static final String VALID_BODY =
            "{\"account\":\"test_user\",\"password\":\"TestPassword123\",\"confirmPassword\":\"TestPassword123\"}";

    @BeforeEach
    void setup() {
        service = mock(AuthService.class);
        limiter = mock(LoginRateLimiter.class);
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(service, limiter, mock(com.joykit.modular.authorization.service.PermissionCatalog.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void registrationSucceeds() throws Exception {
        mvc.perform(post(ApiConstants.AUTH_REGISTER_PATH).contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data").value(true));
        // 注册每次要跑 PBKDF2，必须先过 IP 限流再进业务
        verify(limiter).checkRegisterAllowed("127.0.0.1");
        verify(service).register("test_user", "TestPassword123");
    }

    @Test
    void rateLimitedRegistrationNeverReachesService() throws Exception {
        doThrow(new com.joykit.common.exception.BusinessException(
                com.joykit.common.exception.BusinessException.Kind.RATE_LIMITED, "注册过于频繁，请稍后再试"))
                .when(limiter).checkRegisterAllowed("127.0.0.1");
        mvc.perform(post(ApiConstants.AUTH_REGISTER_PATH).contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isTooManyRequests());
        verifyNoInteractions(service);
    }

    @Test
    void duplicateAccountReturnsConflict() throws Exception {
        doThrow(new DuplicateKeyException("duplicate key violates user_account_pkey")).when(service).register(anyString(), anyString());
        mvc.perform(post(ApiConstants.AUTH_REGISTER_PATH).contentType(MediaType.APPLICATION_JSON)
                .content("{\"account\":\"test_user\",\"password\":\"TestPassword123\",\"confirmPassword\":\"TestPassword123\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("账号已存在"));
    }

    @Test
    void mismatchedPasswordsNeverReachService() throws Exception {
        mvc.perform(post(ApiConstants.AUTH_REGISTER_PATH).contentType(MediaType.APPLICATION_JSON)
                .content("{\"account\":\"test_user\",\"password\":\"TestPassword123\",\"confirmPassword\":\"different\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.errors.passwordConfirmed[0]").value("两次密码不一致"));
        // 校验发生在进入控制器之前：既不调用业务，也不消耗该 IP 的注册限流次数
        verifyNoInteractions(service);
    }

    @Test
    void invalidAccountAndShortPasswordAreRejected() throws Exception {
        mvc.perform(post(ApiConstants.AUTH_REGISTER_PATH).contentType(MediaType.APPLICATION_JSON)
                .content("{\"account\":\"1\",\"password\":\"short\",\"confirmPassword\":\"short\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void serviceStoresHashNotPlaintextAndClaimsAccount() {
        var userMapper = mock(com.joykit.modular.user.mapper.UserMapper.class);
        var authMapper = mock(com.joykit.modular.auth.mapper.AuthMapper.class);
        // MyBatis-Plus 的 INSERT 会回填雪花 id；mock 不会，这里手动模拟
        doAnswer(invocation -> {
            ((com.joykit.modular.user.po.UserPO) invocation.getArgument(0)).setId(12345L);
            return 1;
        }).when(userMapper).insert(any(com.joykit.modular.user.po.UserPO.class));
        // 执行真实的默认方法：注册和后台新建用户共用同一段“占用账号”的代码
        var userAccountMapper = mock(com.joykit.modular.auth.mapper.UserAccountMapper.class,
                org.mockito.Mockito.CALLS_REAL_METHODS);
        var impl = new com.joykit.modular.auth.service.impl.AuthServiceImpl(
                authMapper, userAccountMapper, userMapper,
                new com.joykit.modular.auth.mapping.AuthMapping(), mock(com.joykit.modular.auth.service.JwtTokens.class),
                mock(com.joykit.modular.auth.service.RedisSessions.class), TestTransactions.local());
        impl.register("test_user", "TestPassword123");
        var user = ArgumentCaptor.forClass(com.joykit.modular.user.po.UserPO.class);
        verify(userMapper).insert(user.capture());
        assertEquals("test_user", user.getValue().getAccount());
        assertNotEquals("TestPassword123", user.getValue().getPasswordHash());
        assertTrue(PasswordHasher.matches("TestPassword123", user.getValue().getPasswordHash()));
        // 用户写入后要占用映射表账号，数据库主键兜住并发重复
        var order = inOrder(userMapper, userAccountMapper);
        order.verify(userMapper).insert(any(com.joykit.modular.user.po.UserPO.class));
        order.verify(userAccountMapper).occupy(12345L, "test_user");
        var account = ArgumentCaptor.forClass(com.joykit.modular.auth.po.UserAccountPO.class);
        verify(userAccountMapper).insert(account.capture());
        assertEquals("test_user", account.getValue().getAccountKey());
        assertEquals(12345L, account.getValue().getUserId());
    }

    @Test
    void servicePrechecksAccountBeforeHashing() {
        var userMapper = mock(com.joykit.modular.user.mapper.UserMapper.class);
        var authMapper = mock(com.joykit.modular.auth.mapper.AuthMapper.class);
        when(authMapper.findByAccount("taken")).thenReturn(new com.joykit.modular.user.po.UserPO());
        var userAccountMapper = mock(com.joykit.modular.auth.mapper.UserAccountMapper.class);
        var impl = new com.joykit.modular.auth.service.impl.AuthServiceImpl(
                authMapper, userAccountMapper, userMapper,
                new com.joykit.modular.auth.mapping.AuthMapping(), mock(com.joykit.modular.auth.service.JwtTokens.class),
                mock(com.joykit.modular.auth.service.RedisSessions.class), TestTransactions.local());

        assertThrows(com.joykit.common.exception.BusinessException.class,
                () -> impl.register("taken", "TestPassword123"));
        verify(userMapper, never()).insert(any(com.joykit.modular.user.po.UserPO.class));
        verify(userAccountMapper, never()).insert(any(com.joykit.modular.auth.po.UserAccountPO.class));
    }
}
