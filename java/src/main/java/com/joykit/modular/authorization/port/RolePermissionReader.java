package com.joykit.modular.authorization.port;

import java.util.List;

/** Port for reading currently enabled role-to-permission grants. */
public interface RolePermissionReader {
    List<RolePermissionGrant> findEnabledGrants();

    boolean isEnabledRole(String roleCode);
}
