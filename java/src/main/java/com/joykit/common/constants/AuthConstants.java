package com.joykit.common.constants;

import java.time.Duration;

/** 认证模块的令牌有效期、限流阈值等常量，集中管理避免散落的魔法数字 */
public final class AuthConstants {
    private AuthConstants() {}

    /** 访问令牌有效期 */
    public static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(30);
    /** 刷新令牌有效期 */
    public static final Duration REFRESH_TOKEN_TTL = Duration.ofDays(7);
    /** 允许签发时间略微超前，容忍客户端与服务端的小幅时钟偏差 */
    public static final Duration JWT_ISSUE_SKEW = Duration.ofSeconds(30);
    /** 令牌字符串最大长度，超长直接拒绝，不进入 JWT 解析 */
    public static final int MAX_TOKEN_LENGTH = 4096;

    /** Redis 不可用后的降级窗口，期间只校验访问凭证、不查会话 */
    public static final Duration REDIS_DEGRADE_WINDOW = Duration.ofSeconds(10);
    /** Redis 告警抑制窗口，避免停机期间每个请求都打一条日志 */
    public static final Duration WARN_SUPPRESS_WINDOW = Duration.ofSeconds(10);
    /** 本机登出名单超过此条数时清理已过期条目 */
    public static final int LOCAL_REVOKE_LIMIT = 1000;

    /** 登录：单 IP 在窗口内允许的尝试次数 */
    public static final int LOGIN_IP_LIMIT = 10;
    /** 登录：单 IP 尝试次数的时间窗口 */
    public static final Duration LOGIN_IP_WINDOW = Duration.ofMinutes(1);
    /** 登录：账号连续失败达到此次数后锁定 */
    public static final int FAIL_LOCK_THRESHOLD = 5;
    /** 登录：账号锁定时长 */
    public static final Duration FAIL_LOCK_WINDOW = Duration.ofMinutes(15);
    /** 注册：单 IP 在窗口内允许的注册次数 */
    public static final int REGISTER_IP_LIMIT = 5;
    /** 注册：单 IP 注册次数的时间窗口 */
    public static final Duration REGISTER_IP_WINDOW = Duration.ofHours(1);
}
