package com.joykit.modular.user.po;

/** user_role 的批量查询投影：用户 ID + 角色 ID。 */
public record UserRoleRef(long userId, long roleId) {
}
