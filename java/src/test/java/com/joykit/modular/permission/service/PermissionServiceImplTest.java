package com.joykit.modular.permission.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.joykit.common.exception.BusinessException;
import com.joykit.modular.auth.service.PermissionCatalog;
import com.joykit.modular.permission.dto.PermissionCreateDTO;
import com.joykit.modular.permission.dto.PermissionUpdateDTO;
import com.joykit.modular.permission.mapper.PermissionMapper;
import com.joykit.modular.permission.mapping.PermissionMapping;
import com.joykit.modular.permission.po.PermissionPO;
import com.joykit.modular.permission.service.impl.PermissionServiceImpl;
import com.joykit.modular.role.mapper.RolePermissionMapper;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

class PermissionServiceImplTest {
    private final PermissionMapper permissionMapper = mock(PermissionMapper.class);
    private final RolePermissionMapper rolePermissionMapper = mock(RolePermissionMapper.class);
    private final PermissionCatalog catalog = mock(PermissionCatalog.class);
    private final PermissionServiceImpl service = new PermissionServiceImpl(
            permissionMapper, rolePermissionMapper, new PermissionMapping(), catalog);

    @BeforeEach
    void stubs() {
        when(permissionMapper.selectById(5L)).thenReturn(permission(5L, "user:list", 1));
    }

    @Test
    void deleteRefusesWhileRolesStillUseThePermission() {
        when(rolePermissionMapper.countByPermissionId(5L)).thenReturn(1L);

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(5));

        assertEquals(BusinessException.Kind.CONFLICT, error.kind());
        verify(permissionMapper, never()).deleteById(anyLong());
        verifyNoInteractions(catalog);
    }

    @Test
    void deleteRefreshesThePermissionCache() {
        when(permissionMapper.deleteById(5L)).thenReturn(1);

        assertEquals(1, service.delete(5).getData().deletedCount());
        verify(catalog).refreshAfterCommit();
    }

    @Test
    void disablingAPermissionRefreshesTheCacheButRenamingDoesNot() {
        when(permissionMapper.updateById(any(PermissionPO.class))).thenReturn(1);

        service.update(5, new PermissionUpdateDTO("用户-查询", null, 1));
        verify(catalog, never()).refreshAfterCommit();

        service.update(5, new PermissionUpdateDTO("用户-查询", null, 0));
        verify(catalog).refreshAfterCommit();
    }

    @Test
    void updateOfMissingPermissionIsReportedAsNotFound() {
        assertEquals(BusinessException.Kind.NOT_FOUND, assertThrows(BusinessException.class,
                () -> service.update(404, new PermissionUpdateDTO("用户-查询", null, 1))).kind());
    }

    @Test
    void batchDeleteRejectsEmptyAndOversizedSelections() {
        assertEquals(BusinessException.Kind.VALIDATION, assertThrows(BusinessException.class,
                () -> service.deleteBatch(List.of())).kind());
        assertEquals(BusinessException.Kind.VALIDATION, assertThrows(BusinessException.class,
                () -> service.deleteBatch(LongStream.rangeClosed(1, 101).boxed().toList())).kind());
        verifyNoInteractions(permissionMapper);
    }

    @Test
    void batchDeleteRefusesEverythingWhenAnyPermissionIsAssigned() {
        when(rolePermissionMapper.countByPermissionIds(List.of(5L, 6L))).thenReturn(1L);

        assertEquals(BusinessException.Kind.CONFLICT, assertThrows(BusinessException.class,
                () -> service.deleteBatch(List.of(5L, 6L, 5L))).kind());
        verify(permissionMapper, never()).delete(any());
    }

    @Test
    void batchDeleteRefreshesTheCache() {
        when(permissionMapper.delete(any())).thenReturn(2);

        assertEquals(2, service.deleteBatch(List.of(5L, 6L)).getData().deletedCount());
        verify(catalog).refreshAfterCommit();
    }

    @Test
    void duplicateCodeIsReportedAsConflict() {
        when(permissionMapper.insert(any(PermissionPO.class))).thenThrow(new DuplicateKeyException("permission_code_key"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.create(new PermissionCreateDTO("user:list", "用户-查询", null, 1)));

        assertEquals(BusinessException.Kind.CONFLICT, error.kind());
        assertEquals("权限编码已存在", error.getMessage());
    }

    @Test
    void missingPermissionIsReportedAsNotFound() {
        assertEquals(BusinessException.Kind.NOT_FOUND, assertThrows(BusinessException.class, () -> service.findById(404)).kind());
    }

    private static PermissionPO permission(long id, String code, int status) {
        PermissionPO permission = new PermissionPO();
        permission.setId(id);
        permission.setCode(code);
        permission.setName(code);
        permission.setStatus(status);
        return permission;
    }
}
