package com.joykit.common.constants;

/**
 * 功能权限编码，与数据库 permission.code 一一对应。
 * 格式固定为“模块:动作”，受 permission 表的 CHECK 约束限制（只允许小写字母、数字、下划线和冒号）。
 * 新增编码时必须同时在 V14 迁移的种子数据里补上，否则除了超级管理员谁都分配不到它。
 */
public final class Permissions {
    private Permissions() {
    }

    public static final String USER_LIST = "user:list";
    public static final String USER_CREATE = "user:create";
    public static final String USER_UPDATE = "user:update";
    public static final String USER_DELETE = "user:delete";
    public static final String USER_ASSIGN = "user:assign";

    public static final String ROLE_LIST = "role:list";
    public static final String ROLE_CREATE = "role:create";
    public static final String ROLE_UPDATE = "role:update";
    public static final String ROLE_DELETE = "role:delete";
    public static final String ROLE_ASSIGN = "role:assign";

    public static final String PERMISSION_LIST = "permission:list";
    public static final String PERMISSION_CREATE = "permission:create";
    public static final String PERMISSION_UPDATE = "permission:update";
    public static final String PERMISSION_DELETE = "permission:delete";

    public static final String VIDEO_LIST = "video:list";
    public static final String VIDEO_SYNC = "video:sync";
    public static final String WS_FILE_MANAGE = "ws_file:manage";

    public static final String IMAGE_LIST = "image:list";
    public static final String IMAGE_SYNC = "image:sync";
}
