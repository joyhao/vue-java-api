package com.joykit.modular.user.docs;

public final class UserApiDocs {
    private UserApiDocs() {
    }

    public static final String LIST_SUMMARY = "分页查询用户";
    public static final String LIST_DESCRIPTION =
        "按姓名、邮箱或电话进行不区分大小写的包含查询，按用户 ID 倒序返回；分页参数 pageIndex 从 1 开始，pageSize 默认 10、最大 1000；响应统一包含 code、message、data、timestamp，分页数据为 total、list。";

    public static final String GET_SUMMARY = "查询用户详情";
    public static final String GET_DESCRIPTION = "根据用户 ID 查询资料；用户不存在返回 HTTP 404。";

    public static final String CREATE_SUMMARY = "新增用户";
    public static final String CREATE_DESCRIPTION =
        "提交用户资料、登录账号和初始密码；账号规则与自助注册相同（字母开头，4至32位字母、数字或下划线，忽略首尾空格和大小写后全局唯一），建成的用户与注册用户完全相同，可直接登录。成功返回 HTTP 200 和新建的用户资料；账号或联系电话重复返回 HTTP 409。";

    public static final String UPDATE_SUMMARY = "修改用户";
    public static final String UPDATE_DESCRIPTION =
        "完整更新用户资料；用户不存在返回 HTTP 404，联系电话重复返回 HTTP 409。";

    public static final String DELETE_SUMMARY = "删除用户";
    public static final String DELETE_DESCRIPTION =
        "永久删除指定用户并返回实际删除数量；用户不存在返回 HTTP 404，存在关联约束时返回 HTTP 409。";

    public static final String BATCH_DELETE_SUMMARY = "批量删除用户";
    public static final String BATCH_DELETE_DESCRIPTION =
        "每次提交 1～100 个正整数 ID，自动去重并返回实际删除数量；存在关联约束时回滚本次操作。";

    public static final String DELETE_ALL_SUMMARY = "删除全部用户";
    public static final String DELETE_ALL_DESCRIPTION =
        "危险操作，不受分页和搜索条件限制；confirmation 必须精确填写“删除全部用户”，存在关联约束时回滚本次操作。该接口仅限开发环境，其它环境一律返回 HTTP 403。";

    public static final String ROLES_SUMMARY = "查询用户的角色";
    public static final String ROLES_DESCRIPTION = "返回用户的全部角色（含已停用的）；用户不存在返回 HTTP 404。";

    public static final String ASSIGN_ROLES_SUMMARY = "为用户分配角色";
    public static final String ASSIGN_ROLES_DESCRIPTION =
        "用传入的完整角色 ID 列表替换用户现有的角色，传空列表表示清空；包含不存在的角色返回 HTTP 409。角色发生变化后该用户需要重新登录。只有超级管理员才能把超级管理员角色分配出去，否则返回 HTTP 403。";
}
