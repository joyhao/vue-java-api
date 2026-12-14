package com.joykit.modular.authorization.service;

import java.util.Set;
import java.util.SortedSet;

/** Authorization policy used by API endpoints and application services. */
public interface AuthorizationService {
    boolean isSuperAdmin(Set<String> roleCodes);

    boolean granted(Set<String> roleCodes, String permissionCode);

    boolean grantedAny(Set<String> roleCodes, String... permissionCodes);

    SortedSet<String> permissionsOf(Set<String> roleCodes);
}
