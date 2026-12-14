package com.joykit.modular.role.service;

import com.joykit.modular.role.mapper.RolePermissionMapper;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class RolePermissionUsageImpl implements RolePermissionUsage {
    private final RolePermissionMapper rolePermissionMapper;

    @Override
    public boolean isPermissionAssigned(long permissionId) {
        return rolePermissionMapper.countByPermissionId(permissionId) > 0;
    }

    @Override
    public boolean areAnyPermissionsAssigned(List<Long> permissionIds) {
        return permissionIds != null && !permissionIds.isEmpty()
                && rolePermissionMapper.countByPermissionIds(permissionIds) > 0;
    }
}
