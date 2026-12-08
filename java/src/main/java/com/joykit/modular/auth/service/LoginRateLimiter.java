package com.joykit.modular.auth.service;

import com.joykit.common.constants.AuthConstants;
import com.joykit.common.exception.BusinessException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 登录 / 注册限流，防匿名接口被用来打满 CPU（每次登录或注册都执行 PBKDF2）和爆破密码。
 * 计数器存 Redis，按维度分开计：
 * - 登录 IP 尝试窗口：窗口内的尝试次数（成功也算）超过上限就拒绝，到窗口结束才清零，用来限制 PBKDF2 的 CPU 开销；
 * - 登录 IP 失败窗口：窗口内失败次数超过上限就拒绝，只有失败才计数；
 * - 登录账号失败锁定：同一账号在同一 IP 上失败达到阈值后，一段时间内拒绝这个 IP 再试；
 *   多个 IP 同时失败、总数达到更高的阈值时，才锁定整个账号；
 * - 注册 IP 固定窗口：限制单位时间内的注册次数。
 * Redis 不可用时放行（fail-open）：限流是附加防护，不能反过来把登录打成不可用。
 */
@Component
public class LoginRateLimiter {
    private static final Logger LOG = LoggerFactory.getLogger(LoginRateLimiter.class);

    static final int LOGIN_IP_LIMIT = AuthConstants.LOGIN_IP_LIMIT;
    static final Duration LOGIN_IP_WINDOW = AuthConstants.LOGIN_IP_WINDOW;
    static final int LOGIN_IP_FAILURE_LIMIT = AuthConstants.LOGIN_IP_FAILURE_LIMIT;
    static final int FAIL_LOCK_THRESHOLD = AuthConstants.FAIL_LOCK_THRESHOLD;
    static final int ACCOUNT_FAIL_LOCK_THRESHOLD = AuthConstants.ACCOUNT_FAIL_LOCK_THRESHOLD;
    static final Duration FAIL_LOCK_WINDOW = AuthConstants.FAIL_LOCK_WINDOW;
    static final int REGISTER_IP_LIMIT = AuthConstants.REGISTER_IP_LIMIT;
    static final Duration REGISTER_IP_WINDOW = AuthConstants.REGISTER_IP_WINDOW;
    /** Redis 告警的抑制窗口，避免停机期间每个请求都打一条日志 */
    private static final long WARN_SUPPRESS_MS = AuthConstants.WARN_SUPPRESS_WINDOW.toMillis();

    /**
     * 计数并在首次计数时设置过期时间。INCR 和 EXPIRE 放在同一个脚本里：
     * 分两条命令发送的话，中间进程挂掉或连接断开，会留下一个永不过期的 key，账号被永久锁定。
     */
    private static final DefaultRedisScript<Long> ATTEMPT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
            return count
            """, Long.class);

    private final StringRedisTemplate redis;
    private volatile long warnSuppressUntil;

    public LoginRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * 登录前调用：账号已锁定或 IP 超过上限时抛 RATE_LIMITED。
     * 账号锁定按“账号 + IP”计：只拦住一直在输错的来源。按账号整体锁定的话，
     * 任何人只要对某个账号连输 5 次错密码，就能让账号主人在 15 分钟内也登不进去。
     */
    public void checkLoginAllowed(String ip, String account) {
        try {
            if (read(failKey(account, ip)) >= FAIL_LOCK_THRESHOLD) {
                throw new BusinessException(BusinessException.Kind.RATE_LIMITED,
                        "登录失败次数过多，当前网络暂时无法登录该账号，请 "
                                + FAIL_LOCK_WINDOW.toMinutes() + " 分钟后再试");
            }
            if (read(accountFailKey(account)) >= ACCOUNT_FAIL_LOCK_THRESHOLD) {
                throw new BusinessException(BusinessException.Kind.RATE_LIMITED,
                        "登录失败次数过多，账号已临时锁定，请 " + FAIL_LOCK_WINDOW.toMinutes() + " 分钟后再试");
            }
            if (read(loginIpFailureKey(ip)) >= LOGIN_IP_FAILURE_LIMIT) {
                throw new BusinessException(BusinessException.Kind.RATE_LIMITED,
                        "登录失败次数过多，请稍后再试");
            }
            if (attempt(loginIpKey(ip), LOGIN_IP_WINDOW) > LOGIN_IP_LIMIT) {
                throw new BusinessException(BusinessException.Kind.RATE_LIMITED,
                        "登录尝试过于频繁，请稍后再试");
            }
        } catch (DataAccessException exception) {
            degrade(exception);
        }
    }

    /** 登录失败后调用：累计该账号在这个 IP 上的失败次数、该账号的全局失败次数，以及这个 IP 的失败次数 */
    public void recordLoginFailure(String ip, String account) {
        try {
            attempt(failKey(account, ip), FAIL_LOCK_WINDOW);
            attempt(accountFailKey(account), FAIL_LOCK_WINDOW);
            attempt(loginIpFailureKey(ip), LOGIN_IP_WINDOW);
        } catch (DataAccessException exception) {
            degrade(exception);
        }
    }

    /**
     * 登录成功后调用：清空该账号的失败计数。
     * IP 的尝试次数不清零：它统计的是 PBKDF2 的开销，登录成功同样消耗。
     */
    public void recordLoginSuccess(String ip, String account) {
        try {
            redis.delete(List.of(failKey(account, ip), accountFailKey(account)));
        } catch (DataAccessException exception) {
            degrade(exception);
        }
    }

    /** 注册前调用：同一 IP 注册频率超限时抛 RATE_LIMITED */
    public void checkRegisterAllowed(String ip) {
        try {
            if (attempt(registerIpKey(ip), REGISTER_IP_WINDOW) > REGISTER_IP_LIMIT) {
                throw new BusinessException(BusinessException.Kind.RATE_LIMITED,
                        "注册过于频繁，请稍后再试");
            }
        } catch (DataAccessException exception) {
            degrade(exception);
        }
    }

    /** 计数一次；窗口从首次计数开始算，期间不再续期 */
    private long attempt(String key, Duration window) {
        Long count = redis.execute(ATTEMPT, List.of(key), String.valueOf(window.toSeconds()));
        return count == null ? 0L : count;
    }

    private long read(String key) {
        String value = redis.opsForValue().get(key);
        if (value == null) return 0L;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException exception) {
            return 0L;
        }
    }

    private void degrade(DataAccessException exception) {
        if (System.currentTimeMillis() < warnSuppressUntil) return;
        warnSuppressUntil = System.currentTimeMillis() + WARN_SUPPRESS_MS;
        LOG.warn("Redis 不可用，登录限流暂时失效（放行）", exception);
    }

    /** 某个账号在某个 IP 上的失败计数 */
    private static String failKey(String account, String ip) {
        return "joykit:auth:rl:fail:" + normalize(account) + ":" + ip;
    }

    /** 某个账号在所有 IP 上的失败计数总和 */
    private static String accountFailKey(String account) {
        return "joykit:auth:rl:fail-all:" + normalize(account);
    }

    /**
     * 账号去空白并按固定规则转小写：登录查询用的是 trim 后的账号，
     * 这里若用原始入参，" alice" 和 "alice" 会被算成两个账号，失败锁定就绕过了。
     * 指定 Locale.ROOT 是因为系统 locale 会改变大小写转换结果（如土耳其语的 I）。
     */
    private static String normalize(String account) {
        return account.trim().toLowerCase(Locale.ROOT);
    }

    private static String loginIpKey(String ip) { return "joykit:auth:rl:login-ip:" + ip; }

    private static String loginIpFailureKey(String ip) { return "joykit:auth:rl:login-ip-fail:" + ip; }

    private static String registerIpKey(String ip) { return "joykit:auth:rl:register-ip:" + ip; }
}
