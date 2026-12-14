package com.joykit.modular.auth.controller;

import com.joykit.common.constants.ApiConstants;
import com.joykit.common.exception.BusinessException;
import com.joykit.common.result.Result;
import com.joykit.modular.auth.dto.LoginDTO;
import com.joykit.modular.auth.dto.RefreshDTO;
import com.joykit.modular.auth.dto.RegisterDTO;
import com.joykit.modular.auth.interceptor.AuthInterceptor;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.auth.service.LoginRateLimiter;
import com.joykit.modular.authorization.service.AuthorizationService;
import com.joykit.modular.auth.vo.CurrentUserVO;
import com.joykit.modular.auth.vo.LoginVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;

@RequiredArgsConstructor
@Tag(name = "认证管理")
@RestController
@RequestMapping(ApiConstants.AUTH_PATH)
public class AuthController {
    private final AuthService auth;
    private final LoginRateLimiter rateLimiter;
    private final AuthorizationService permissions;

    @Value("${app.auth.refresh-cookie-secure:true}")
    private boolean refreshCookieSecure;

    @Operation(summary = "注册账号")
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public Result<Boolean> register(@Valid @RequestBody RegisterDTO body, HttpServletRequest request) {
        // 注册是匿名接口且每次要跑 PBKDF2：先限流，再进业务
        rateLimiter.checkRegisterAllowed(clientIp(request));
        try {
            auth.register(body.account(), body.password());
        } catch (DuplicateKeyException exception) {
            Throwable cause = exception.getMostSpecificCause();
            if (cause.getMessage() != null && cause.getMessage().contains("user_account_pkey")) {
                throw new BusinessException(
                        BusinessException.Kind.CONFLICT, "账号已存在");
            }
            throw exception;
        }
        return Result.success(true);
    }

    @Operation(summary = "账号登录")
    @PostMapping("/login")
    public Result<LoginVO> login(@Valid @RequestBody LoginDTO body, HttpServletRequest request,
                                 HttpServletResponse response) {
        // 账号先 trim，限流和查询用同一个值：否则 " alice" 和 "alice" 会算成两个账号，失败锁定可被绕过
        String account = body.account();
        String ip = clientIp(request);
        // 登录是匿名接口且每次要跑 PBKDF2：先限流（账号失败锁定 + IP 尝试/失败窗口），再进业务
        rateLimiter.checkLoginAllowed(ip, account);
        var login = auth.login(account, body.password(), body.clientType());
        // 彻底禁止浏览器或中间代理服务器缓存当前的响应内容
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (login == null) {
            rateLimiter.recordLoginFailure(ip, account);
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return Result.fail(401, "账号或密码错误，或账号已停用", null);
        }
        rateLimiter.recordLoginSuccess(ip, account);
        return loginResult(login, request, response);
    }

    @Operation(summary = "刷新登录凭证")
    @PostMapping("/refresh")
    public Result<LoginVO> refresh(@Valid @RequestBody(required = false) RefreshDTO body,
                                   HttpServletRequest request, HttpServletResponse response) {
        // APP 端从请求体取刷新令牌；WEB 端请求体可空，从 HttpOnly Cookie 取
        String refreshToken = body != null && body.refreshToken() != null ? body.refreshToken() : refreshCookie(request);
        var login = auth.refresh(refreshToken);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (login == null) {
            response.setStatus(401);
            return Result.fail(401, "登录已失效，请重新登录", null);
        }
        return loginResult(login, request, response);
    }

    private Result<LoginVO> loginResult(AuthService.Login login, HttpServletRequest request, HttpServletResponse response) {
        boolean web = "WEB".equals(login.user().clientType());
        if (web) {
            if (login.refreshToken() != null) {
                // cookie 的有效期跟着刷新令牌的剩余寿命走，令牌到期 cookie 同时失效
                long maxAge = Math.max(0, Duration.between(Instant.now(), login.refreshTokenExpiresAt()).getSeconds());
                String cookie = refreshCookieHeader(login.refreshToken(), maxAge);
                response.addHeader(HttpHeaders.SET_COOKIE, cookie);
            }
        }
        // WEB 端刷新令牌走 HttpOnly Cookie，不放进响应体；APP 端放响应体
        String refreshToken = web ? null : login.refreshToken();
        LoginVO vo = new LoginVO(
                CurrentUserVO.of(login.user(), permissions.permissionsOf(login.user().roles())),
                login.accessToken(),
                login.accessTokenExpiresAt(),
                refreshToken,
                login.refreshTokenExpiresAt()
        );
        return Result.success(vo);
    }

    @Operation(summary = "获取当前登录用户", description = "返回角色与权限编码，前端据此显示菜单；真正的权限校验始终在后端")
    @GetMapping("/me")
    public Result<CurrentUserVO> me(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        // 拦截器已经校验过令牌并把身份放进了请求属性，这里不再校验第二次（每次校验都要访问一次 Redis）
        var user = AuthInterceptor.identity(request);
        if (user == null) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return Result.fail(401, "登录已过期或已在其他设备登录", null);
        }
        return Result.success(CurrentUserVO.of(user, permissions.permissionsOf(user.roles())));
    }

    @Operation(summary = "退出登录")
    @PostMapping("/logout")
    public Result<Boolean> logout(HttpServletRequest request, HttpServletResponse response) {
        auth.logout(token(request));
        response.addHeader(HttpHeaders.SET_COOKIE, refreshCookieHeader("", 0));
        return Result.success(true);
    }

    public static String token(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.startsWith("Bearer ")) return authorization.substring(7);
        return null;
    }

    /**
     * 只用 TCP 对端地址。不信任 X-Forwarded-For（客户端可伪造）；
     * 部署在反向代理后面时应配置 server.forward-headers-strategy，让 servlet 容器以受信方式解析该头。
     */
    static String clientIp(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        return remote == null || remote.isBlank() ? "unknown" : remote;
    }

    private static String refreshCookie(HttpServletRequest request) {
        if (request.getCookies() != null) for (var cookie : request.getCookies())
            if ("joykit_refresh".equals(cookie.getName())) return cookie.getValue();
        return null;
    }

    private String refreshCookieHeader(String token, long maxAge) {
        return ResponseCookie.from("joykit_refresh", token).httpOnly(true).secure(refreshCookieSecure)
                .sameSite("Strict").path(ApiConstants.AUTH_PATH).maxAge(maxAge).build().toString();
    }
}
