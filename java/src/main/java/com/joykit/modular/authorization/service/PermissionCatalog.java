package com.joykit.modular.authorization.service;

import com.joykit.common.constants.AuthConstants;
import com.joykit.modular.authorization.port.RolePermissionGrant;
import com.joykit.modular.authorization.port.RolePermissionReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Resolves permissions against the shared database on each authorization decision.
 * Avoiding a JVM-local cache keeps policy changes consistent across API instances.
 */
@Component
@RequiredArgsConstructor
public class PermissionCatalog implements AuthorizationService {
    private final RolePermissionReader rolePermissionReader;

    @Override
    public boolean isSuperAdmin(Set<String> roleCodes) {
        return roleCodes != null && roleCodes.contains(AuthConstants.SUPER_ADMIN_ROLE)
                && rolePermissionReader.isEnabledRole(AuthConstants.SUPER_ADMIN_ROLE);
    }

    @Override
    public boolean granted(Set<String> roleCodes, String permissionCode) {
        if (isSuperAdmin(roleCodes)) return true;
        if (roleCodes == null || roleCodes.isEmpty() || permissionCode == null || permissionCode.isBlank()) {
            return false;
        }
        Map<String, Set<String>> grants = load();
        for (String roleCode : roleCodes) {
            Set<String> rolePermissions = grants.get(roleCode);
            if (rolePermissions != null && rolePermissions.contains(permissionCode)) return true;
        }
        return false;
    }

    @Override
    public boolean grantedAny(Set<String> roleCodes, String... permissionCodes) {
        if (isSuperAdmin(roleCodes)) return true;
        if (roleCodes == null || roleCodes.isEmpty() || permissionCodes == null || permissionCodes.length == 0) {
            return false;
        }
        Set<String> required = new HashSet<>();
        for (String permissionCode : permissionCodes) {
            if (permissionCode != null && !permissionCode.isBlank()) required.add(permissionCode);
        }
        if (required.isEmpty()) return false;

        Map<String, Set<String>> grants = load();
        for (String roleCode : roleCodes) {
            Set<String> rolePermissions = grants.get(roleCode);
            if (rolePermissions != null && rolePermissions.stream().anyMatch(required::contains)) return true;
        }
        return false;
    }

    @Override
    public SortedSet<String> permissionsOf(Set<String> roleCodes) {
        SortedSet<String> result = new TreeSet<>();
        if (roleCodes == null || roleCodes.isEmpty()) return result;
        Map<String, Set<String>> grants = load();
        if (isSuperAdmin(roleCodes)) {
            grants.values().forEach(result::addAll);
            return result;
        }
        for (String roleCode : roleCodes) {
            Set<String> rolePermissions = grants.get(roleCode);
            if (rolePermissions != null) result.addAll(rolePermissions);
        }
        return result;
    }

    private Map<String, Set<String>> load() {
        Map<String, Set<String>> grants = new HashMap<>();
        for (RolePermissionGrant grant : rolePermissionReader.findEnabledGrants()) {
            grants.computeIfAbsent(grant.roleCode(), ignored -> new HashSet<>()).add(grant.permissionCode());
        }
        Map<String, Set<String>> snapshot = new HashMap<>(grants.size());
        grants.forEach((role, permissions) -> snapshot.put(role, Set.copyOf(permissions)));
        return Map.copyOf(snapshot);
    }
}
