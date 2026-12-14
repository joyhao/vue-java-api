package com.joykit.modular.role.service;

import java.util.List;

/** Role-module contract for checking permission references before deletion. */
public interface RolePermissionUsage {
    boolean isPermissionAssigned(long permissionId);

    boolean areAnyPermissionsAssigned(List<Long> permissionIds);
}
