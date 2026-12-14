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

import lombok.RequiredArgsConstructor;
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

    /** 用户启用中的角色编码写入令牌；授权策略会从共享数据库读取最新权限映射。 */
    private Set<String> rolesOf(long userId) {
        List<String> codes = authMapper.selectRoleCodes(userId);
        return codes == null ? Set.of() : Set.copyOf(codes);
    }

    @Override
    public Identity authenticate(String token) {
        var verified = jwtTokens.verify(token, "access");
        if (verified == null) return null;

        // Redis 是跨实例共享的会话状态源；连接异常直接抛出，由异常处理器返回 503。
        return sessions.active(verified.user(), verified.sessionId()) ? verified.user() : null;
    }

    @Override
    public void logout(String token) {
        var verified = jwtTokens.verify(token, "access");
        if (verified == null) return;
        sessions.revoke(verified.user(), verified.sessionId());
    }

    @Override
    public void revokeSessions(long userId) {
        sessions.revokeAll(userId);
    }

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

    @Override
    public Login refresh(String refreshToken) {
        var verified = jwtTokens.verify(refreshToken, "refresh");
        if (verified == null) return null;

        UserPO user = authMapper.findEnabledUser(verified.user().id());
        if (user == null) return null;


        var login = issue(authMapping.poToIdentity(user, verified.user().clientType(), rolesOf(user.getId())),
                verified.expiresAt(), verified.sessionId());
        // 刷新令牌轮换（原子 CAS）：把 Redis 会话里登记的旧令牌哈希换成新令牌哈希，返回值决定这次刷新的结局——
        // ROTATED   旧令牌匹配成功，已换新，可以发新凭证；
        // REPLAYED  旧令牌已被用过一次仍被提交，判定泄露，脚本已把整个会话吊销，必须重新登录；
        // NOT_FOUND 会话不存在或不属于该令牌（已过期/已在别处登录），同样拒绝。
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
