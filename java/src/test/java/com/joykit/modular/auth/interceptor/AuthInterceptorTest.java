package com.joykit.modular.auth.interceptor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.joykit.common.annotation.RequirePermission;
import com.joykit.common.constants.ApiConstants;
import com.joykit.common.exception.GlobalExceptionHandler;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.authorization.service.PermissionCatalog;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.method.HandlerMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

class AuthInterceptorTest {
    private static final String TOKEN = "access-token";
    private final AuthService auth = mock(AuthService.class);
    private final PermissionCatalog catalog = mock(PermissionCatalog.class);
    private final AuthService.Identity identity = new AuthService.Identity(7, "alice", "Alice", "WEB", Set.of("admin"));
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new TestController(), new VideoController())
                .addInterceptors(new AuthInterceptor(new ObjectMapper(), auth, catalog))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        when(auth.authenticate(TOKEN)).thenReturn(identity);
    }

    @Test
    void anonymousAuthEndpointsSkipAuthentication() throws Exception {
        mvc.perform(post(ApiConstants.AUTH_LOGIN_PATH).header("X-Requested-With", "joykit"))
                .andExpect(status().isOk());
        verifyNoInteractions(auth, catalog);
    }

    @Test
    void crossSiteWritesAreRejectedBeforeAnythingElse() throws Exception {
        mvc.perform(post(ApiConstants.AUTH_LOGIN_PATH)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("不允许跨站请求"));
        mvc.perform(post("/api/echo").header("X-Requested-With", "joykit").header("Sec-Fetch-Site", "cross-site"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(auth, catalog);
    }

    @Test
    void missingOrInvalidTokenIsUnauthorized() throws Exception {
        when(auth.authenticate((String) null)).thenReturn(null);

        mvc.perform(get(ApiConstants.ROLE_PATH)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("登录已过期，请重新登录"));
        verifyNoInteractions(catalog);
    }

    @Test
    void sufficientPermissionIsAllowed() throws Exception {
        when(catalog.grantedAny(identity.roles(), "role:list")).thenReturn(true);

        mvc.perform(get(ApiConstants.ROLE_PATH).header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk());
    }

    @Test
    void missingPermissionIsForbidden() throws Exception {
        when(catalog.grantedAny(identity.roles(), "role:list")).thenReturn(false);

        mvc.perform(get(ApiConstants.ROLE_PATH).header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权执行此操作"));
    }

    @Test
    void endpointWithoutDeclaredPermissionIsDenied() throws Exception {
        // 默认拒绝：漏写 @RequirePermission 的接口对所有人关闭，而不是对所有人开放
        mvc.perform(get("/api/undeclared").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("接口未开放"));
        verifyNoInteractions(catalog);
    }

    @Test
    void classLevelPermissionCoversEveryMethod() throws Exception {
        mvc.perform(get(ApiConstants.VIDEO_PATH + "/page").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
        when(catalog.grantedAny(identity.roles(), "video:list")).thenReturn(true);
        mvc.perform(get(ApiConstants.VIDEO_PATH + "/page").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk());
    }

    @Test
    void methodLevelPermissionOverridesClassLevel() throws Exception {
        when(catalog.grantedAny(any(), anyString())).thenReturn(true);
        when(catalog.grantedAny(identity.roles(), "video:sync")).thenReturn(false);

        mvc.perform(post(ApiConstants.VIDEO_PATH + "/sync").header("X-Requested-With", "joykit")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
    }

    @Test
    void authenticatedEndpointsNeedNoPermissionAndExposeIdentity() throws Exception {
        mvc.perform(get(ApiConstants.AUTH_ME_PATH).header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(content().string("alice"));
        verifyNoInteractions(catalog);
    }

    @Test
    void anonymousEndpointsDoNotExposeIdentity() throws Exception {
        // 匿名接口不做登录校验，自然也没有身份可取
        mvc.perform(post(ApiConstants.AUTH_LOGIN_PATH).header("X-Requested-With", "joykit"))
                .andExpect(status().isOk())
                .andExpect(content().string("none"));
    }

    @Test
    void invalidJsonOnWriteIsStillReportedAsBadRequest() throws Exception {
        when(catalog.grantedAny(any(), anyString())).thenReturn(true);
        mvc.perform(post("/api/echo").header("X-Requested-With", "joykit")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void anyOfTheDeclaredPermissionsIsEnough() throws Exception {
        // “分配角色”要用到角色列表：只持有 user:assign 的人也必须能访问 /roles/all
        when(catalog.grantedAny(identity.roles(), "role:list", "user:assign")).thenReturn(true);
        mvc.perform(get("/api/any").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk());

        when(catalog.grantedAny(identity.roles(), "role:list", "user:assign")).thenReturn(false);
        mvc.perform(get("/api/any").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingEndpointsAreHiddenFromAnonymousCallers() throws Exception {
        // 路径不存在或方法不匹配时请求到不了拦截器：未登录的人一律 401，不能靠 404/405 探测接口
        mvc.perform(get("/api/ghost")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("登录已过期，请重新登录"));
        mvc.perform(get(ApiConstants.ROLE_PATH + "/page")).andExpect(status().isUnauthorized());
        verifyNoInteractions(auth, catalog);

        // 匿名接口和 /api 之外的路径不受影响
        mvc.perform(get(ApiConstants.AUTH_LOGIN_PATH)).andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/ghost")).andExpect(status().isNotFound());
    }

    @Test
    void requiredPermissionResolutionPrefersTheMethod() throws Exception {
        assertNull(AuthInterceptor.requiredPermission(new Object()));
        assertArrayEquals(new String[] {"video:sync"}, AuthInterceptor.requiredPermission(
                new HandlerMethod(new VideoController(), VideoController.class.getDeclaredMethod("sync"))));
        assertArrayEquals(new String[] {"video:list"}, AuthInterceptor.requiredPermission(
                new HandlerMethod(new VideoController(), VideoController.class.getDeclaredMethod("videos"))));
        assertArrayEquals(new String[] {"role:list", "user:assign"}, AuthInterceptor.requiredPermission(
                new HandlerMethod(new TestController(), TestController.class.getDeclaredMethod("any"))));
    }

    @RestController
    static class TestController {
        @GetMapping("/api/any")
        @RequirePermission({"role:list", "user:assign"})
        String any() { return "any"; }

        @GetMapping(ApiConstants.ROLE_PATH)
        @RequirePermission("role:list")
        String roles() { return "roles"; }

        @GetMapping("/api/undeclared")
        String undeclared() { return "undeclared"; }

        @GetMapping(ApiConstants.AUTH_ME_PATH)
        String me(jakarta.servlet.http.HttpServletRequest request) {
            AuthService.Identity identity = AuthInterceptor.identity(request);
            return identity == null ? "none" : identity.account();
        }

        @PostMapping(ApiConstants.AUTH_LOGIN_PATH)
        String anonymous(jakarta.servlet.http.HttpServletRequest request) {
            return AuthInterceptor.identity(request) == null ? "none" : "leak";
        }

        @PostMapping("/api/echo")
        @RequirePermission("role:list")
        String echo(@org.springframework.web.bind.annotation.RequestBody java.util.Map<String, Object> body) { return "ok"; }
    }

    /** 类级权限覆盖全部接口，个别接口可以用方法级注解收紧 */
    @RestController
    @RequirePermission("video:list")
    static class VideoController {
        @GetMapping(ApiConstants.VIDEO_PATH + "/page")
        String videos() { return "videos"; }

        @PostMapping(ApiConstants.VIDEO_PATH + "/sync")
        @RequirePermission("video:sync")
        String sync() { return "sync"; }
    }
}
