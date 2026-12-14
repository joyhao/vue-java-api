package com.joykit.modular.role.po;

import lombok.Data;

/** “角色编码 → 功能编码”的查询投影，不对应数据库表。 */
@Data
public class RolePermissionCodePO {
    private String roleCode;
    private String permissionCode;
}
