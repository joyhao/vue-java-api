package com.joykit.modular.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.joykit.modular.authorization.port.RolePermissionGrant;
import com.joykit.modular.authorization.port.RolePermissionReader;
import com.joykit.modular.authorization.service.PermissionCatalog;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class PermissionCatalogTest {
    private final RolePermissionReader reader = mock(RolePermissionReader.class);
    private final PermissionCatalog catalog = new PermissionCatalog(reader);

    @Test
    void superAdminBypassesTheGrantLookup() {
        when(reader.isEnabledRole("super_admin")).thenReturn(true);
        assertTrue(catalog.granted(Set.of("super_admin"), "user:list"));
        assertTrue(catalog.grantedAny(Set.of("super_admin"), "unknown:permission"));
        verify(reader, org.mockito.Mockito.never()).findEnabledGrants();
    }

    @Test
    void permissionIsGrantedThroughAnyActiveRole() {
        when(reader.findEnabledGrants()).thenReturn(List.of(
                grant("admin", "user:list"), grant("admin", "user:delete"), grant("viewer", "role:list")));

        assertTrue(catalog.granted(Set.of("viewer", "admin"), "user:list"));
        assertTrue(catalog.grantedAny(Set.of("admin"), "role:list", "user:delete"));
        assertFalse(catalog.granted(Set.of("viewer"), "user:delete"));
    }

    @Test
    void decisionsReadTheSharedSourceInsteadOfKeepingAnInstanceCache() {
        when(reader.findEnabledGrants()).thenReturn(
                List.of(grant("admin", "user:list")), List.of(grant("admin", "user:delete")));

        assertTrue(catalog.granted(Set.of("admin"), "user:list"));
        assertFalse(catalog.granted(Set.of("admin"), "user:list"));
        assertTrue(catalog.granted(Set.of("admin"), "user:delete"));
        verify(reader, org.mockito.Mockito.times(3)).findEnabledGrants();
    }

    @Test
    void permissionListIsSortedAndDeduplicatedAcrossRoles() {
        when(reader.isEnabledRole("super_admin")).thenReturn(true);
        when(reader.findEnabledGrants()).thenReturn(List.of(
                grant("viewer", "user:list"), grant("admin", "user:list"), grant("admin", "role:assign")));

        assertEquals(List.of("role:assign", "user:list"), catalog.permissionsOf(Set.of("viewer", "admin")).stream().toList());
        assertEquals(List.of("role:assign", "user:list"), catalog.permissionsOf(Set.of("super_admin")).stream().toList());
    }

    @Test
    void databaseFailurePropagatesSoAuthorizationFailsClosed() {
        when(reader.findEnabledGrants()).thenThrow(new DataAccessResourceFailureException("down"));

        assertThrows(DataAccessResourceFailureException.class,
                () -> catalog.granted(Set.of("admin"), "user:list"));
    }

    private static RolePermissionGrant grant(String role, String permission) {
        return new RolePermissionGrant(role, permission);
    }
}
