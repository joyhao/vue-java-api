package com.joykit.modular.authorization.port;

/** Read model crossing from the role module into authorization policy. */
public record RolePermissionGrant(String roleCode, String permissionCode) {}
