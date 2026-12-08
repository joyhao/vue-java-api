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

    /** 角色 → 功能权限缓存的存活时间；别的实例上改了权限，最迟这么久之后生效 */
    public static final Duration PERMISSION_CACHE_TTL = Duration.ofSeconds(30);
    /** 超级管理员角色编码：拥有全部权限，且只有超级管理员能分配或修改它 */
    public static final String SUPER_ADMIN_ROLE = "super_admin";

    /** 登录账号的格式：注册和后台新建用户共用，登录时按它查 user_account 映射表 */
    public static final String ACCOUNT_PATTERN = "[A-Za-z][A-Za-z0-9_]{3,31}";
    public static final String ACCOUNT_MESSAGE = "账号须以字母开头，由4至32位字母、数字或下划线组成";
    /** 密码长度范围：注册和后台新建用户共用 */
    public static final int PASSWORD_MIN_LENGTH = 8;
    public static final int PASSWORD_MAX_LENGTH = 128;

    /**
     * 登录：单 IP 在窗口内允许的尝试次数，成功也算。每次尝试都要跑一次 PBKDF2，
     * 这个上限只用来限制 CPU 开销，所以给得比较宽，同一个出口 IP 后面的正常用户不会互相挤占。
     */
    public static final int LOGIN_IP_LIMIT = 60;
    /** 登录：单 IP 尝试次数的时间窗口 */
    public static final Duration LOGIN_IP_WINDOW = Duration.ofMinutes(1);
    /** 登录：单 IP 在窗口内允许的失败次数，只有失败才计数 */
    public static final int LOGIN_IP_FAILURE_LIMIT = 10;
    /** 登录：同一账号在同一 IP 上失败达到此次数后，这个 IP 暂时不能再登录该账号 */
    public static final int FAIL_LOCK_THRESHOLD = 5;
    /** 登录：同一账号在所有 IP 上的失败总数达到此次数后锁定整个账号 */
    public static final int ACCOUNT_FAIL_LOCK_THRESHOLD = 30;
    /** 登录：账号锁定时长 */
    public static final Duration FAIL_LOCK_WINDOW = Duration.ofMinutes(15);
    /** 注册：单 IP 在窗口内允许的注册次数 */
    public static final int REGISTER_IP_LIMIT = 5;
    /** 注册：单 IP 注册次数的时间窗口 */
    public static final Duration REGISTER_IP_WINDOW = Duration.ofHours(1);
}
