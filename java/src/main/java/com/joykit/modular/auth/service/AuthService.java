package com.joykit.modular.auth.service;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.time.Instant;

/**
 * 认证服务接口：只声明“能做什么”，具体实现在 {@link com.joykit.modular.auth.service.impl.AuthServiceImpl}。
 *
 * <p>注意：接口里也能定义数据类型（enum / record），它们隐式是 public static。
 */
public interface AuthService {

    /**
     * 客户端类型：WEB 端把刷新令牌放 HttpOnly Cookie，APP 端放响应体
     */
    enum ClientType {WEB, APP}

    /**
     * 登录用户的身份快照：从 JWT 还原出来，在 service 层内部传递，也可作为 /auth/me 的响应
     */
    record Identity(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            String account,
            String name,
            String clientType) { }

    /**
     * 登录 / 刷新的结果：身份 + 访问令牌 + 刷新令牌及各自的过期时刻
     */
    record Login(Identity user, String accessToken, Instant accessTokenExpiresAt,
                 String refreshToken, Instant refreshTokenExpiresAt) {
        /**
         * 不带刷新令牌的简化构造器（refresh 相关字段填 null）
         */
        public Login(Identity user, String accessToken, Instant accessTokenExpiresAt) {
            this(user, accessToken, accessTokenExpiresAt, null, null);
        }
    }

    // ==================== 方法声明（描述“能做什么操作”）====================

    /**
     * 用刷新令牌换取新的访问令牌与刷新令牌；失败返回 null
     */
    Login refresh(String refreshToken);

    /**
     * 注册账号：账号已存在时抛 CONFLICT 业务异常
     */
    void register(String account, String password);

    /**
     * 账号密码登录：成功返回凭证与身份，失败返回 null
     */
    Login login(String account, String password, ClientType clientType);

    /**
     * 校验访问令牌，返回令牌对应的用户身份；令牌无效返回 null
     */
    Identity authenticate(String token);

    /**
     * 登出：吊销该令牌对应的会话
     */
    void logout(String token);
}
