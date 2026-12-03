package com.joykit.modular.auth.service.impl;

import com.joykit.common.constants.AuthConstants;
import com.joykit.modular.auth.mapper.AuthMapper;
import com.joykit.modular.auth.mapper.UserAccountMapper;
import com.joykit.modular.auth.mapping.AuthMapping;
import com.joykit.modular.auth.po.UserAccountPO;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.auth.service.PasswordHasher;
import com.joykit.modular.auth.service.RedisSessions.Rotation;
import com.joykit.modular.user.mapper.UserMapper;
import com.joykit.modular.user.po.UserPO;

import java.time.Instant;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import static java.util.UUID.randomUUID;

@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {
    private final AuthMapper authMapper;
    private final UserAccountMapper userAccountMapper;
    private final UserMapper userMapper;
    private final AuthMapping authMapping;
    private final com.joykit.modular.auth.service.JwtTokens jwtTokens;
    private final com.joykit.modular.auth.service.RedisSessions sessions;
    private final String dummyHash = PasswordHasher.hash("not-a-real-user-password");
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AuthServiceImpl.class);
    /**
     * 本机登出名单超过这个条数时清理一次
     */
    private static final int LOCAL_REVOKE_LIMIT = AuthConstants.LOCAL_REVOKE_LIMIT;
    /** 降级截止时刻：Redis 不可用后到这个时刻前只校验访问凭证、不查会话 */
    private volatile Instant redisDownUntil = Instant.EPOCH;
    /**
     * Redis 不可用期间在本机登出的会话（sid -> 凭证过期时间），降级放行时仍然拒绝
     */
    private final ConcurrentHashMap<String, Instant> revokedLocally = new ConcurrentHashMap<>();

    @Override
    @org.springframework.transaction.annotation.Transactional
    public void register(String account, String password) {
        // 应用层预检查：常规重复账号免跑密码哈希；并发冲突由下面映射表主键兜底
        if (authMapper.findByAccount(account) != null) {
            throw new com.joykit.common.exception.BusinessException(
                    com.joykit.common.exception.BusinessException.Kind.CONFLICT, "账号已存在2");
        }
        String passwordHash = PasswordHasher.hash(password);
        UserPO user = new UserPO();
        user.setAccount(account);
        user.setName(account);
        user.setPasswordHash(passwordHash);
        user.setStatus(1);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(user.getCreatedAt());
        userMapper.insert(user);
        // 写映射表占用账号：主键冲突会抛 DuplicateKeyException，由 controller 转成 409
        UserAccountPO userAccount = new UserAccountPO();
        userAccount.setAccountKey(account.toLowerCase(java.util.Locale.ROOT));
        userAccount.setUserId(user.getId());
        userAccountMapper.insert(userAccount);

    }

    @Override
    public Login login(String account, String password, ClientType clientType) {
        // 不要给这个方法加 @Transactional：查用户和更新登录时间各自自动提交，
        // 数据库连接只在执行这两条语句的瞬间占用，耗时的密码校验期间不占用连接。
        // 被一个大事务包住时，并发登录会把连接池占满。
        UserPO user = authMapper.findByAccount(account.trim());


        String hashStr = user == null || user.getPasswordHash() == null
                ? dummyHash : user.getPasswordHash();
        boolean valid = PasswordHasher.matches(password, hashStr);

        if (user == null || !valid || !Objects.equals(user.getStatus(), 1)) return null;

        Instant now = Instant.now();
        String sid = randomUUID().toString();
        Identity identity = authMapping.poToIdentity(user, clientType.name());

        var login = issue(identity, now.plus(AuthConstants.REFRESH_TOKEN_TTL), sid);


        // 先写 Redis 再写数据库：Redis 不可用时这里抛异常，数据库不会被改动
        sessions.start(login.user(), sid, login.refreshToken(), login.refreshTokenExpiresAt());


        // 校验期间用户可能已被删除：更新不到行就吊销刚建的会话，不发凭证
        if (authMapper.updateLastLogin(user.getId(), now) == 0) {
            sessions.revoke(login.user(), sid);
            return null;
        }

        return login;
    }


    /**
     * 校验访问令牌（access token）并取出令牌对应的用户身份，供 /auth/me 等需要登录态的接口使用。
     *
     * <p>校验内容：JWT 签名、issuer/audience、token_type、过期时间、签发时间；
     * 还会检查 Redis 会话是否仍然有效（除非处于 Redis 降级窗口），以及本机登出名单。
     *
     * @param token 前端在 Authorization: Bearer 头里携带的访问令牌
     * @return 校验通过返回用户身份（id/account/name/clientType）；令牌无效、已过期、
     * 会话已吊销或用户已登出时返回 null，调用方据此判定为未登录
     */
    @Override
    public Identity authenticate(String token) {
        // 1. 验签并校验 issuer/audience、token_type=access、过期与签发时间；无效直接判定未登录
        var verified = jwtTokens.verify(token, "access");
        if (verified == null) return null;

        // 2. 本机登出名单：Redis 不可用期间的登出记录，在凭证过期前一直有效
        if (revokedLocally.containsKey(verified.sessionId())) return null;

        // 3. 降级窗口内跳过 Redis 会话检查，只信任已验签的凭证
        if (Instant.now().isBefore(redisDownUntil)) return verified.user();

        try {
            // 4. 正常路径：会话被登出/吊销后 active 为 false，拒绝访问
            return sessions.active(verified.user(), verified.sessionId()) ? verified.user() : null;
        } catch (DataAccessException exception) {
            // 5. Redis 不可用：开启降级窗口，期间只验凭证不查会话。
            //    代价是窗口内被吊销的会话仍会被接受，但 access token 本身会过期，风险有限。
            redisDownUntil = Instant.now().plus(AuthConstants.REDIS_DEGRADE_WINDOW);
            LOG.warn("Redis 不可用，接下来 {} 秒只校验访问凭证、不检查会话",
                    AuthConstants.REDIS_DEGRADE_WINDOW.getSeconds(), exception);
            return verified.user();
        }
    }

    @Override
    public void logout(String token) {
        var verified = jwtTokens.verify(token, "access");
        if (verified == null) return;
        try {
            sessions.revoke(verified.user(), verified.sessionId());
        } catch (org.springframework.dao.DataAccessException exception) {
            // Redis 不可用时登出只在本机生效，避免降级期间已登出的凭证仍被接受
            LOG.warn("Redis 不可用，登出仅在本机生效", exception);
            revokedLocally.put(verified.sessionId(), verified.expiresAt());
            // 条目要等凭证过期才失效，长时间不可用时清理一下已过期的
            if (revokedLocally.size() > LOCAL_REVOKE_LIMIT) {
                revokedLocally.values().removeIf(deadline -> deadline.isBefore(Instant.now()));
            }
        }
    }

    @Override
    public Login refresh(String refreshToken) {
        var verified = jwtTokens.verify(refreshToken, "refresh");
        if (verified == null) return null;
        UserPO user = authMapper.findEnabledUser(verified.user().id());
        if (user == null) return null;
        var login = issue(authMapping.poToIdentity(user, verified.user().clientType()), verified.expiresAt(), verified.sessionId());
        Rotation rotation = sessions.rotate(login.user(), verified.sessionId(), refreshToken, login.refreshToken());
        if (rotation == Rotation.REPLAYED) {
            // 旧 refresh token 被重放：脚本已把整个会话吊销，持有者和真正用户都要重新登录
            LOG.warn("refresh token 重放，会话已吊销：userId={} clientType={}", user.getId(), verified.user().clientType());
        }
        return rotation == Rotation.ROTATED ? login : null;
    }

    private Login issue(Identity user, Instant refreshTokenExpiresAt, String sid) {
        Instant accessTokenExpiresAt = Instant.now().plus(AuthConstants.ACCESS_TOKEN_TTL);
        // access token 的寿命不能超过 refresh token
        if (accessTokenExpiresAt.isAfter(refreshTokenExpiresAt)) {
            accessTokenExpiresAt = refreshTokenExpiresAt;
        }

        String accessToken = jwtTokens.issue(user, "access", accessTokenExpiresAt, sid);
        String refreshToken = jwtTokens.issue(user, "refresh", refreshTokenExpiresAt, sid);
        Login login = new Login(user, accessToken, accessTokenExpiresAt, refreshToken, refreshTokenExpiresAt);
        return login;
    }
}
