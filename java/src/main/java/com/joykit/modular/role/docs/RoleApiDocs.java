package com.joykit.modular.role.docs;

public final class RoleApiDocs {
    private RoleApiDocs() {
    }

    public static final String PAGE_SUMMARY = "分页查询角色";
    public static final String PAGE_DESCRIPTION =
        "按角色编码或名称进行不区分大小写的包含查询，可按状态过滤，按角色 ID 倒序返回；分页参数 pageIndex 从 1 开始，pageSize 默认 10、最大 1000；withCount 为 false 时不统计总数，响应的 total 为 null。";

    public static final String ALL_SUMMARY = "查询全部角色";
    public static final String ALL_DESCRIPTION = "返回全部角色（含停用的），角色数量少不分页，用于下拉选择。";

    public static final String GET_SUMMARY = "查询角色详情";
    public static final String GET_DESCRIPTION = "根据角色 ID 查询；角色不存在返回 HTTP 404。";

    public static final String CREATE_SUMMARY = "新增角色";
    public static final String CREATE_DESCRIPTION =
        "角色编码须以小写字母开头，只能包含小写字母、数字和下划线，创建后不可修改；编码重复返回 HTTP 409。";

    public static final String UPDATE_SUMMARY = "修改角色";
    public static final String UPDATE_DESCRIPTION =
        "修改名称、描述和状态；角色不存在返回 HTTP 404。停用后该角色立即不再参与鉴权。修改超级管理员角色需要操作者本人是超级管理员，否则返回 HTTP 403。";

    public static final String DELETE_SUMMARY = "删除角色";
    public static final String DELETE_DESCRIPTION =
        "已分配给用户的角色不能删除，返回 HTTP 409；角色不存在返回 HTTP 404。删除后其功能关联自动清理。";

    public static final String BATCH_DELETE_SUMMARY = "批量删除角色";
    public static final String BATCH_DELETE_DESCRIPTION =
        "每次提交 1～100 个正整数 ID，自动去重并返回实际删除数量；其中任何一个已分配给用户都会整体回滚并返回 HTTP 409。";

    public static final String PERMISSIONS_SUMMARY = "查询角色的功能权限";
    public static final String PERMISSIONS_DESCRIPTION = "返回角色当前拥有的功能 ID 列表（字符串形式的雪花 ID）。";

    public static final String ASSIGN_SUMMARY = "为角色分配功能权限";
    public static final String ASSIGN_DESCRIPTION =
        "用传入的完整功能 ID 列表替换角色现有的权限，传空列表表示清空；包含不存在的功能返回 HTTP 409。提交成功后权限缓存立即刷新，无需用户重新登录。";
}
