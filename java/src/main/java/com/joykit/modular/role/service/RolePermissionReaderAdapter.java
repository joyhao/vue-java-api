package com.joykit.modular.role.service;

import com.joykit.modular.authorization.port.RolePermissionGrant;
import com.joykit.modular.authorization.port.RolePermissionReader;
import com.joykit.modular.role.mapper.RoleMapper;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Keeps authorization policy independent of role persistence details. */
@Component
@RequiredArgsConstructor
public class RolePermissionReaderAdapter implements RolePermissionReader {
    private final RoleMapper roleMapper;

    @Override
    public List<RolePermissionGrant> findEnabledGrants() {
        return roleMapper.selectRolePermissionCodes().stream()
                .map(row -> new RolePermissionGrant(row.getRoleCode(), row.getPermissionCode()))
                .toList();
    }

    @Override
    public boolean isEnabledRole(String roleCode) {
        return roleMapper.isEnabledRole(roleCode);
    }
}
