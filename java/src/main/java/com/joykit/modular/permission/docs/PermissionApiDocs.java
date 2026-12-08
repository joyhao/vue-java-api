package com.joykit.modular.permission.docs;

public final class PermissionApiDocs {
    private PermissionApiDocs() {
    }

    public static final String PAGE_SUMMARY = "分页查询功能";
    public static final String PAGE_DESCRIPTION =
        "按权限编码或名称进行不区分大小写的包含查询，可按状态过滤，按功能 ID 倒序返回；分页参数 pageIndex 从 1 开始，pageSize 默认 10、最大 1000；withCount 为 false 时不统计总数，响应的 total 为 null。";

    public static final String ALL_SUMMARY = "查询全部功能";
    public static final String ALL_DESCRIPTION = "返回全部功能（含停用的），按权限编码升序，用于分配界面。";

    public static final String GET_SUMMARY = "查询功能详情";
    public static final String GET_DESCRIPTION = "根据功能 ID 查询；功能不存在返回 HTTP 404。";

    public static final String CREATE_SUMMARY = "新增功能";
    public static final String CREATE_DESCRIPTION =
        "权限编码格式为“模块:动作”，例如 user:list，只能包含小写字母、数字和下划线，创建后不可修改；编码重复返回 HTTP 409。新增的编码只有在接口上用 @RequirePermission 引用后才会真正生效。";

    public static final String UPDATE_SUMMARY = "修改功能";
    public static final String UPDATE_DESCRIPTION =
        "修改名称、描述和状态；功能不存在返回 HTTP 404。停用后所有角色立即失去该权限。";

    public static final String DELETE_SUMMARY = "删除功能";
    public static final String DELETE_DESCRIPTION =
        "已分配给角色的功能不能删除，返回 HTTP 409；功能不存在返回 HTTP 404。";

    public static final String BATCH_DELETE_SUMMARY = "批量删除功能";
    public static final String BATCH_DELETE_DESCRIPTION =
        "每次提交 1～100 个正整数 ID，自动去重并返回实际删除数量；其中任何一个已分配给角色都会整体回滚并返回 HTTP 409。";
}
