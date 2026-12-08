package com.joykit.modular.role.po;

import lombok.Data;

/** “角色编码 → 功能编码”的一行，只用于权限缓存整表加载，不对应任何表 */
@Data
public class RolePermissionCodePO {
    private String roleCode;
    private String permissionCode;
}
