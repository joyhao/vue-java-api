package com.joykit.modular.auth.service;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;
import java.util.Set;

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
            @JsonIgnore long id, // 仅内部使用（JWT subject / 会话键），不返回给前端
            String account,
            String name,
            String clientType,
            /** 启用中的角色编码，签发时写进访问令牌；授权时按角色读取共享权限数据 */
            Set<String> roles) {
        /**
         * 不带角色的简化构造器（用于没有角色信息的场景，例如单元测试）
         */
        public Identity(long id, String account, String name, String clientType) {
            this(id, account, name, clientType, Set.of());
        }
    }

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
     * 校验访问令牌（access token）并取出令牌对应的用户身份，供 /auth/me 等需要登录态的接口使用。
     *
     * <p>校验内容：JWT 签名、issuer/audience、token_type、过期时间和签发时间，
     * 并检查共享 Redis 中的会话状态。Redis 不可用时认证失败并由异常处理器返回服务不可用。
     *
     * @param token 前端在 Authorization: Bearer 头里携带的访问令牌
     * @return 校验通过返回用户身份（id/account/name/clientType）；令牌无效、已过期、
     *         会话已吊销或用户已登出时返回 null，调用方据此判定为未登录
     */
    Identity authenticate(String token);

    /**
     * 登出：吊销该令牌对应的会话
     */
    void logout(String token);

    /**
     * 吊销某个用户在所有客户端上的会话：用户被停用或删除时由用户模块调用。
     *
     * <p>authenticate 校验访问令牌时不读用户表，不会自己发现用户已经停用或被删除；
     * 不主动吊销的话，对方手里的访问令牌最长还能用到过期（30 分钟）。
     * Redis 不可用时抛 DataAccessException，调用方应让本次操作失败，不要跳过吊销继续改数据库。
     */
    void revokeSessions(long userId);
}
