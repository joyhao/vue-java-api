package com.joykit.modular.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.joykit.modular.role.mapper.RoleMapper;
import com.joykit.modular.role.po.RolePermissionCodePO;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class PermissionCatalogTest {
    private final RoleMapper roleMapper = mock(RoleMapper.class);
    private final PermissionCatalog catalog = new PermissionCatalog(roleMapper);

    private static AuthService.Identity user(String... roles) {
        return new AuthService.Identity(1, "alice", "Alice", "WEB", Set.of(roles));
    }

    private static RolePermissionCodePO grant(String role, String permission) {
        RolePermissionCodePO row = new RolePermissionCodePO();
        row.setRoleCode(role);
        row.setPermissionCode(permission);
        return row;
    }

    @Test
    void superAdminBypassesTheCache() {
        assertTrue(catalog.granted(user("super_admin", "nothing-else"), "user:list"));
        assertTrue(catalog.granted(user("super_admin"), null));
        // 超级管理员不查缓存，也就不会触发数据库加载
        verifyNoInteractions(roleMapper);
    }

    @Test
    void permissionIsGrantedThroughAnyRole() {
        when(roleMapper.selectRolePermissionCodes()).thenReturn(List.of(
                grant("admin", "user:list"), grant("admin", "user:delete"), grant("viewer", "role:list")));

        assertTrue(catalog.granted(user("viewer", "admin"), "user:list"));
        assertTrue(catalog.granted(user("admin"), "user:delete"));
        // 角色里有权限才行：拥有别的角色的权限不算
        assertFalse(catalog.granted(user("viewer"), "user:list"));
        assertFalse(catalog.granted(user("admin"), "role:delete"));
    }

    @Test
    void userWithoutRolesOrWithUnknownRoleIsDenied() {
        when(roleMapper.selectRolePermissionCodes()).thenReturn(List.of(grant("admin", "user:list")));

        assertFalse(catalog.granted(user(), "user:list"));
        assertFalse(catalog.granted(user("ghost"), "user:list"));
        assertFalse(catalog.granted(null, "user:list"));
        assertFalse(catalog.granted(user("admin"), " "));
    }

    @Test
    void snapshotIsReusedUntilItExpires() {
        when(roleMapper.selectRolePermissionCodes()).thenReturn(List.of(grant("admin", "user:list")));

        // 高并发下每个请求都要鉴权：过期前只查一次库
        for (int i = 0; i < 50; i++) assertTrue(catalog.granted(user("admin"), "user:list"));
        verify(roleMapper, times(1)).selectRolePermissionCodes();
    }

    @Test
    void refreshNowReloadsImmediately() {
        when(roleMapper.selectRolePermissionCodes()).thenReturn(
                List.of(grant("admin", "user:list")), List.of(grant("admin", "user:delete")));

        assertTrue(catalog.granted(user("admin"), "user:list"));
        // 角色的权限被改了：提交后强制重新加载，撤掉的权限马上失效
        catalog.refreshNow();
        assertFalse(catalog.granted(user("admin"), "user:list"));
        assertTrue(catalog.granted(user("admin"), "user:delete"));
        verify(roleMapper, times(2)).selectRolePermissionCodes();
    }

    @Test
    void databaseFailureKeepsTheLastGoodSnapshot() {
        when(roleMapper.selectRolePermissionCodes())
                .thenReturn(List.of(grant("admin", "user:list")))
                .thenThrow(new DataAccessResourceFailureException("down"));

        assertTrue(catalog.granted(user("admin"), "user:list"));
        // 刷新失败不能把已经加载好的权限清掉，否则数据库抖一下所有人都被拒绝
        catalog.refreshNow();
        assertTrue(catalog.granted(user("admin"), "user:list"));
    }

    @Test
    void grantedAnyPassesWithOneMatchingPermission() {
        when(roleMapper.selectRolePermissionCodes()).thenReturn(List.of(
                grant("operator", "user:assign"), grant("viewer", "user:list")));

        assertTrue(catalog.grantedAny(user("operator"), "role:list", "user:assign"));
        assertTrue(catalog.grantedAny(user("operator"), "user:assign"));
        assertFalse(catalog.grantedAny(user("operator"), "role:list", "role:assign"));
        assertFalse(catalog.grantedAny(user("operator")));
        assertFalse(catalog.grantedAny(null, "user:list"));
    }

    @Test
    void permissionsOfUnionsTheUsersRolesAndGivesSuperAdminEverything() {
        when(roleMapper.selectRolePermissionCodes()).thenReturn(List.of(
                grant("viewer", "user:list"), grant("admin", "user:list"), grant("admin", "role:assign")));

        // 同一个权限经多个角色获得只出现一次，结果按编码排序便于前端比对
        assertEquals(List.of("role:assign", "user:list"), catalog.permissionsOf(user("viewer", "admin")).stream().toList());
        assertEquals(List.of("user:list"), catalog.permissionsOf(user("viewer")).stream().toList());
        assertEquals(List.of(), catalog.permissionsOf(user("ghost")).stream().toList());
        assertEquals(List.of(), catalog.permissionsOf(null).stream().toList());
        assertEquals(List.of("role:assign", "user:list"), catalog.permissionsOf(user("super_admin")).stream().toList());
    }

    @Test
    void databaseFailureBeforeFirstLoadDeniesEveryone() {
        when(roleMapper.selectRolePermissionCodes())
                .thenThrow(new DataAccessResourceFailureException("down"))
                .thenReturn(List.of(grant("admin", "user:list")));

        // 从没加载成功过：没有可沿用的数据，只能拒绝（授权宁可拒绝，不可放行）
        assertFalse(catalog.granted(user("admin"), "user:list"));
        catalog.refreshNow();
        assertTrue(catalog.granted(user("admin"), "user:list"));
    }
}
