package com.joykit.modular.auth.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.joykit.common.annotation.RequirePermission;
import com.joykit.common.constants.ApiConstants;
import com.joykit.common.result.Result;
import com.joykit.modular.auth.constants.AnonymousPaths;
import com.joykit.modular.auth.constants.AuthenticatedPaths;
import com.joykit.modular.auth.controller.AuthController;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.authorization.service.AuthorizationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * /api/** 的统一入口：防跨站、校验登录态、校验功能权限。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {
    /**
     * 校验通过的用户身份放在这个请求属性里，后面的控制器直接取用，不必再校验一次令牌
     */
    static String name = AuthInterceptor.class.getName();

    public static final String IDENTITY_ATTRIBUTE = name + ".identity";

    private final ObjectMapper objectMapper;
    private final AuthService auth;
    private final AuthorizationService permissions;

    /**
     * 取出当前登录用户；没有经过本拦截器的请求返回 null
     */
    public static AuthService.Identity identity(HttpServletRequest request) {
        Object attribute = request.getAttribute(IDENTITY_ATTRIBUTE);
        AuthService.Identity identity = (AuthService.Identity) attribute;
        return identity;
    }

    /**
     * 这个路径是否要求功能权限：匿名接口和仅需登录的接口不要求
     */
    static boolean requiresPermission(String path) {
        return !AnonymousPaths.PATHS.contains(path) && !AuthenticatedPaths.PATHS.contains(path);
    }

    /**
     * 路径不存在或方法不匹配时请求到不了 {@link #preHandle}，由全局异常处理代为判断：
     * /api 下需要登录的路径，对未登录的人统一回答 401，不透露接口是否存在。
     */
    public static boolean hidesFromAnonymous(String path) {
        return path.startsWith(ApiConstants.API_PREFIX + "/") && !AnonymousPaths.PATHS.contains(path);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        String method = request.getMethod();
        boolean safe = "GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method);
        if (!safe) {
            String fetchSite = request.getHeader("Sec-Fetch-Site");
            if ("cross-site".equals(fetchSite) || !"joykit".equals(request.getHeader("X-Requested-With"))) {
                return reject(response, 403, "不允许跨站请求");
            }
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        // 下载链接由上传模块校验短期随机票据，浏览器下载导航无法携带 Bearer 请求头。
        if ("GET".equals(method) && path.matches("/api/uploads/download/[A-Za-z0-9_-]{43}")) return true;
        if ("GET".equals(method) && path.matches("/api/ws-uploads/download/[A-Za-z0-9_-]{43}")) return true;
        if (AnonymousPaths.PATHS.contains(path)) return true;

        AuthService.Identity identity = auth.authenticate(AuthController.token(request));
        if (identity == null) return reject(response, 401, "登录已过期，请重新登录");
        request.setAttribute(IDENTITY_ATTRIBUTE, identity);
        if (AuthenticatedPaths.PATHS.contains(path)) return true;

        String[] required = requiredPermission(handler);
        if (required == null || required.length == 0) {
            // 默认拒绝：没有声明权限的接口不是“登录就能用”，而是对所有人关闭
            log.error("接口没有声明所需权限，已拒绝访问：{} {}", method, path);
            return reject(response, 403, "接口未开放");
        }
        if (!permissions.grantedAny(identity.roles(), required)) {
            log.warn("用户 {} 缺少权限 {}，拒绝访问 {} {}", identity.account(), String.join("|", required), method, path);
            return reject(response, 403, "无权执行此操作");
        }
        return true;
    }

    /**
     * 方法上的声明优先于类上的；都没有返回 null
     */
    static String[] requiredPermission(Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) return null;
        RequirePermission onMethod = AnnotatedElementUtils.findMergedAnnotation(
                handlerMethod.getMethod(), RequirePermission.class);
        if (onMethod != null) return onMethod.value();
        RequirePermission onType = AnnotatedElementUtils.findMergedAnnotation(
                ClassUtils.getUserClass(handlerMethod.getBeanType()), RequirePermission.class);
        return onType == null ? null : onType.value();
    }

    private boolean reject(HttpServletResponse response, int status, String message) throws Exception {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        objectMapper.writeValue(response.getWriter(), Result.fail(status, message, null));
        return false;
    }
}
