package com.joykit.modular.auth.service.impl;

import com.joykit.common.constants.AuthConstants;
import com.joykit.common.exception.BusinessException;
import com.joykit.modular.auth.mapper.AuthMapper;
import com.joykit.modular.auth.mapper.UserAccountMapper;
import com.joykit.modular.auth.mapping.AuthMapping;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.auth.service.PasswordHasher;
import com.joykit.modular.auth.service.RedisSessions.Rotation;
import com.joykit.modular.user.mapper.UserMapper;
import com.joykit.modular.user.po.UserPO;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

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
    private final TransactionTemplate transaction;
    private final String dummyHash = PasswordHasher.hash("not-a-real-user-password");
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AuthServiceImpl.class);
    /**
     * 本机登出名单超过这个条数时清理一次
     */
    private static final int LOCAL_REVOKE_LIMIT = AuthConstants.LOCAL_REVOKE_LIMIT;
    /**
     * 降级截止时刻：Redis 不可用后到这个时刻前只校验访问凭证、不查会话
     */
    private volatile Instant redisDownUntil = Instant.EPOCH;

    /**
     * Redis 不可用期间在本机登出的会话（sid -> 用户与旧凭证过期时间）。
     * 降级放行时仍然拒绝，等 Redis 恢复后再补发吊销。
     */
    private record LocalRevoke(Identity user, Instant deadline) {
    }

    private final ConcurrentHashMap<String, LocalRevoke> revokedLocally = new ConcurrentHashMap<>();

    @Override
    public void register(String account, String password) {
        // 查重和 PBKDF2 都放在事务外：进事务的那一刻就会占用数据库连接，
        // 而密码哈希要跑几十万次迭代，放在事务里会让匿名注册请求把连接池占满。
        if (authMapper.findByAccount(account) != null) {
            throw new BusinessException(
                    BusinessException.Kind.CONFLICT, "账号已存在");
        }
        String passwordHash = PasswordHasher.hash(password);
        // 只有两条写入在事务里：映射表主键冲突时用户的插入一并回滚
        transaction.executeWithoutResult(status -> insertUser(account, passwordHash));
    }

    private void insertUser(String account, String passwordHash) {
        UserPO user = new UserPO();
        user.setAccount(account);
        user.setName(account);
        user.setPasswordHash(passwordHash);
        user.setStatus(1);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(user.getCreatedAt());
        userMapper.insert(user);
        // 占用账号：主键冲突会抛 DuplicateKeyException，由 controller 转成 409
        userAccountMapper.occupy(user.getId(), account);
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
        Identity identity = authMapping.poToIdentity(user, clientType.name(), rolesOf(user.getId()));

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

    /** 用户启用中的角色编码，写进令牌。签发时查一次库，之后每次鉴权都不用再查 */
    private Set<String> rolesOf(long userId) {
        List<String> codes = authMapper.selectRoleCodes(userId);
        return codes == null ? Set.of() : Set.copyOf(codes);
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
            boolean active = sessions.active(verified.user(), verified.sessionId());
            // 能连上 Redis 说明已恢复：把故障期间只记在本机的登出补发过去
            flushLocalRevokes();
            return active ? verified.user() : null;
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
            flushLocalRevokes();
        } catch (DataAccessException exception) {
            // Redis 不可用时登出先记在本机：降级放行、刷新令牌都认这份名单，等 Redis 恢复后再补发吊销
            LOG.warn("Redis 不可用，登出暂记本机，Redis 恢复后补发", exception);
            revokedLocally.put(verified.sessionId(), new LocalRevoke(verified.user(), verified.expiresAt()));
            // 名单过长时清理旧凭证已过期的条目，避免长时间不可用把内存撑大
            if (revokedLocally.size() > LOCAL_REVOKE_LIMIT) {
                revokedLocally.values().removeIf(revoke -> revoke.deadline().isBefore(Instant.now()));
            }
        }
    }

    @Override
    public void revokeSessions(long userId) {
        // 不走降级也不记本机名单：调用方正要停用或删除这个用户，吊销失败就必须让那次操作失败
        sessions.revokeAll(userId);
    }

    /**
     * 把故障期间只记在本机的登出补发到 Redis；Redis 仍不可用时保留剩余条目，下次再试
     */
    private void flushLocalRevokes() {
        if (revokedLocally.isEmpty()) return;
        try {
            for (var iterator = revokedLocally.entrySet().iterator(); iterator.hasNext(); ) {
                var entry = iterator.next();
                sessions.revoke(entry.getValue().user(), entry.getKey());
                iterator.remove();
            }
        } catch (DataAccessException exception) {
            LOG.warn("Redis 仍不可用，本机登出名单稍后继续补发", exception);
        }
    }

    @Override
    public Login refresh(String refreshToken) {
        var verified = jwtTokens.verify(refreshToken, "refresh");
        if (verified == null) return null;
        // Redis 故障期间登出的会话在 Redis 里还没被吊销，不拦的话可以借刷新拿到新的访问凭证
        if (revokedLocally.containsKey(verified.sessionId())) return null;


        UserPO user = authMapper.findEnabledUser(verified.user().id());
        if (user == null) return null;


        var login = issue(authMapping.poToIdentity(user, verified.user().clientType(), rolesOf(user.getId())),
                verified.expiresAt(), verified.sessionId());
        // 刷新令牌轮换（原子 CAS）：把 Redis 会话里登记的旧令牌哈希换成新令牌哈希，返回值决定这次刷新的结局——
        // ROTATED   旧令牌匹配成功，已换新，可以发新凭证；
        // REPLAYED  旧令牌已被用过一次仍被提交，判定泄露，脚本已把整个会话吊销，必须重新登录；
        // NOT_FOUND 会话不存在或不属于该令牌（已过期/已在别处登录），同样拒绝。
        Rotation rotation = sessions.rotate(login.user(), verified.sessionId(), refreshToken, login.refreshToken());
        flushLocalRevokes();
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
