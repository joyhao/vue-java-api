package com.joykit.modular.role.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.joykit.common.constants.AuthConstants;
import com.joykit.common.exception.BusinessException;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.auth.service.PermissionCatalog;
import com.joykit.modular.permission.mapper.PermissionMapper;
import com.joykit.modular.permission.po.PermissionPO;
import com.joykit.modular.role.dto.RoleCreateDTO;
import com.joykit.modular.role.dto.RoleUpdateDTO;
import com.joykit.modular.role.mapper.RoleMapper;
import com.joykit.modular.role.mapper.RolePermissionMapper;
import com.joykit.modular.role.mapping.RoleMapping;
import com.joykit.modular.role.po.RolePO;
import com.joykit.modular.role.service.impl.RoleServiceImpl;
import com.joykit.modular.user.mapper.UserRoleMapper;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

class RoleServiceImplTest {
    private static final AuthService.Identity ADMIN = new AuthService.Identity(9, "admin", "Admin", "WEB", Set.of("admin"));
    private static final AuthService.Identity ROOT = new AuthService.Identity(
            1, "root", "Root", "WEB", Set.of(AuthConstants.SUPER_ADMIN_ROLE));

    private final RoleMapper roleMapper = mock(RoleMapper.class);
    private final RolePermissionMapper rolePermissionMapper = mock(RolePermissionMapper.class);
    private final UserRoleMapper userRoleMapper = mock(UserRoleMapper.class);
    private final PermissionMapper permissionMapper = mock(PermissionMapper.class);
    private final PermissionCatalog catalog = mock(PermissionCatalog.class);
    private final RoleServiceImpl service = new RoleServiceImpl(
            roleMapper, rolePermissionMapper, userRoleMapper, permissionMapper, new RoleMapping(), catalog);

    @BeforeEach
    void stubs() {
        when(roleMapper.selectById(5L)).thenReturn(role(5L, "editor", 1));
        when(roleMapper.selectById(1000L)).thenReturn(role(1000L, AuthConstants.SUPER_ADMIN_ROLE, 1));
        when(catalog.isSuperAdmin(ROOT)).thenReturn(true);
    }

    @Test
    void deleteRefusesWhileUsersStillHoldTheRole() {
        when(userRoleMapper.countByRoleIds(List.of(5L))).thenReturn(2L);

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(5, ADMIN));

        assertEquals(BusinessException.Kind.CONFLICT, error.kind());
        verify(roleMapper, never()).deleteById(anyLong());
        verifyNoInteractions(catalog);
    }

    @Test
    void deleteRefreshesThePermissionCache() {
        when(roleMapper.deleteById(5L)).thenReturn(1);

        assertEquals(1, service.delete(5, ADMIN).getData().deletedCount());
        verify(catalog).refreshAfterCommit();
    }

    @Test
    void onlySuperAdminMayTouchTheSuperAdminRole() {
        // 否则有 role:update / role:assign 的人就能把它改到让自己成为超级管理员
        assertEquals(BusinessException.Kind.FORBIDDEN, assertThrows(BusinessException.class,
                () -> service.update(1000, new RoleUpdateDTO("Root", null, 0), ADMIN)).kind());
        assertEquals(BusinessException.Kind.FORBIDDEN, assertThrows(BusinessException.class,
                () -> service.delete(1000, ADMIN)).kind());
        assertEquals(BusinessException.Kind.FORBIDDEN, assertThrows(BusinessException.class,
                () -> service.assignPermissions(1000, List.of(), ADMIN)).kind());

        verify(roleMapper, never()).updateById(any(RolePO.class));
        verifyNoInteractions(rolePermissionMapper, userRoleMapper);
    }

    @Test
    void assignedPermissionsAreReadBackForAnOrdinaryRole() {
        when(rolePermissionMapper.selectPermissionIds(5L)).thenReturn(List.of(3L, 1L));

        // 分配权限弹窗靠它回显已勾选的项：普通角色以 role_permission 里登记的为准
        assertEquals(List.of("3", "1"), service.findPermissionIds(5).getData());
        // 普通角色不读功能表
        verifyNoInteractions(permissionMapper);
    }

    @Test
    void superAdminPermissionsAreFixedAndNeverStored() {
        PermissionPO first = new PermissionPO();
        first.setId(11L);
        PermissionPO second = new PermissionPO();
        second.setId(12L);
        when(permissionMapper.selectList(any())).thenReturn(List.of(first, second));

        var result = service.assignPermissions(1000, List.of(11L), ROOT);

        // 超级管理员角色的权限集永远是“全部功能”，提交什么都不会写 role_permission
        assertEquals(List.of("11", "12"), result.getData());
        assertEquals(List.of("11", "12"), service.findPermissionIds(1000).getData());
        verifyNoInteractions(rolePermissionMapper);
        verify(catalog, never()).refreshAfterCommit();
    }

    @Test
    void assignWritesOnlyTheDifference() {
        when(rolePermissionMapper.selectPermissionIds(5L)).thenReturn(List.of(1L, 2L));
        when(permissionMapper.selectCount(any())).thenReturn(2L);
        List<Long> wanted = List.of(3L, 2L, 3L);

        var result = service.assignPermissions(5, wanted, ADMIN);

        assertEquals(List.of("2", "3"), result.getData());
        verify(rolePermissionMapper).deleteByPermissionIds(5L, List.of(1L));
        verify(rolePermissionMapper).insertRolePermissions(5L, List.of(3L));
        verify(catalog).refreshAfterCommit();
    }

    @Test
    void assignRejectsPermissionsThatDoNotExist() {
        when(permissionMapper.selectCount(any())).thenReturn(1L);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.assignPermissions(5, List.of(1L, 2L), ADMIN));

        assertEquals(BusinessException.Kind.CONFLICT, error.kind());
        verifyNoInteractions(rolePermissionMapper);
    }

    @Test
    void assignRejectsOversizedListsBeforeTouchingTheDatabase() {
        List<Long> tooMany = LongStream.rangeClosed(1, 501).boxed().toList();

        assertEquals(BusinessException.Kind.VALIDATION, assertThrows(BusinessException.class,
                () -> service.assignPermissions(5, tooMany, ADMIN)).kind());
        assertEquals(BusinessException.Kind.VALIDATION, assertThrows(BusinessException.class,
                () -> service.assignPermissions(5, null, ADMIN)).kind());
        verifyNoInteractions(rolePermissionMapper, permissionMapper);
    }

    @Test
    void clearingEveryPermissionOfARoleIsAllowed() {
        when(rolePermissionMapper.selectPermissionIds(5L)).thenReturn(List.of(1L));

        assertEquals(List.of(), service.assignPermissions(5, List.of(), ADMIN).getData());
        verify(rolePermissionMapper).deleteByPermissionIds(5L, List.of(1L));
        verify(rolePermissionMapper, never()).insertRolePermissions(anyLong(), any());
    }

    @Test
    void batchDeleteRejectsEmptyAndOversizedSelections() {
        assertEquals(BusinessException.Kind.VALIDATION, assertThrows(BusinessException.class,
                () -> service.deleteBatch(List.of(), ADMIN)).kind());
        assertEquals(BusinessException.Kind.VALIDATION, assertThrows(BusinessException.class,
                () -> service.deleteBatch(LongStream.rangeClosed(1, 101).boxed().toList(), ADMIN)).kind());
        assertEquals(BusinessException.Kind.VALIDATION, assertThrows(BusinessException.class,
                () -> service.deleteBatch(List.of(0L), ADMIN)).kind());
        verifyNoInteractions(roleMapper);
    }

    @Test
    void batchDeleteRefusesTheWholeSelectionWhenAnyRoleIsAssigned() {
        when(roleMapper.selectList(any())).thenReturn(List.of(role(5L, "editor", 1), role(6L, "viewer", 1)));
        when(userRoleMapper.countByRoleIds(List.of(5L, 6L))).thenReturn(1L);

        assertEquals(BusinessException.Kind.CONFLICT, assertThrows(BusinessException.class,
                () -> service.deleteBatch(List.of(5L, 6L, 5L), ADMIN)).kind());
        verify(roleMapper, never()).delete(any());
    }

    @Test
    void batchDeleteRemovesDistinctIdsAndRefreshesTheCache() {
        when(roleMapper.selectList(any())).thenReturn(List.of(role(5L, "editor", 1)));
        when(roleMapper.delete(any())).thenReturn(1);

        assertEquals(1, service.deleteBatch(List.of(5L, 5L), ADMIN).getData().deletedCount());
        verify(catalog).refreshAfterCommit();
    }

    @Test
    void cacheIsRefreshedOnlyWhenStatusChanges() {
        when(roleMapper.updateById(any(RolePO.class))).thenReturn(1);

        service.update(5, new RoleUpdateDTO("Editor", null, 1), ADMIN);
        verify(catalog, never()).refreshAfterCommit();

        service.update(5, new RoleUpdateDTO("Editor", null, 0), ADMIN);
        verify(catalog).refreshAfterCommit();
    }

    @Test
    void updateOfMissingRoleIsReportedAsNotFound() {
        assertEquals(BusinessException.Kind.NOT_FOUND, assertThrows(BusinessException.class,
                () -> service.update(404, new RoleUpdateDTO("Editor", null, 1), ADMIN)).kind());
    }

    @Test
    void duplicateCodeIsReportedAsConflict() {
        when(roleMapper.insert(any(RolePO.class))).thenThrow(new DuplicateKeyException("role_code_key"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.create(new RoleCreateDTO("editor", "Editor", null, 1)));

        assertEquals(BusinessException.Kind.CONFLICT, error.kind());
        assertEquals("角色编码已存在", error.getMessage());
    }

    private static RolePO role(long id, String code, int status) {
        RolePO role = new RolePO();
        role.setId(id);
        role.setCode(code);
        role.setName(code);
        role.setStatus(status);
        return role;
    }
}
