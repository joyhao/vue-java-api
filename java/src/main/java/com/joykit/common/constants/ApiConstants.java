package com.joykit.common.constants;

public final class ApiConstants {
    public static final String API_PREFIX = "/api";

    /** 模块根路径 */
    public static final String AUTH_PATH = API_PREFIX + "/auth";
    public static final String USER_PATH = API_PREFIX + "/users";
    public static final String ROLE_PATH = API_PREFIX + "/roles";
    public static final String PERMISSION_PATH = API_PREFIX + "/permissions";
    public static final String VIDEO_PATH = API_PREFIX + "/videos";
    public static final String UPLOAD_PATH = API_PREFIX + "/uploads";

    /** 认证模块固定端点 */
    public static final String AUTH_REGISTER_PATH = AUTH_PATH + "/register";
    public static final String AUTH_LOGIN_PATH = AUTH_PATH + "/login";
    public static final String AUTH_REFRESH_PATH = AUTH_PATH + "/refresh";
    public static final String AUTH_ME_PATH = AUTH_PATH + "/me";
    public static final String AUTH_LOGOUT_PATH = AUTH_PATH + "/logout";

    private ApiConstants() {
    }
}
