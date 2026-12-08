package com.joykit.config;

import com.joykit.common.constants.ApiConstants;
import com.joykit.modular.auth.interceptor.AuthInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 注册 /api/** 的统一入口拦截器：防跨站、校验登录态、校验功能权限。
 * 具体逻辑在 {@link AuthInterceptor}。
 */
@Configuration
@RequiredArgsConstructor
public class AuthWebConfig implements WebMvcConfigurer {
    private final AuthInterceptor authInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor).addPathPatterns(ApiConstants.API_PREFIX + "/**").order(-100);
    }
}
