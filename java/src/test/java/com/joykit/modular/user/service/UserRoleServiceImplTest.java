package com.joykit.modular.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.joykit.common.constants.AuthConstants;
import com.joykit.common.exception.BusinessException;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.authorization.service.AuthorizationService;
import com.joykit.modular.role.service.RoleDirectory;
import com.joykit.modular.role.vo.RoleVO;
import com.joykit.modular.user.mapper.UserMapper;
import com.joykit.modular.user.mapper.UserRoleMapper;
import com.joykit.modular.user.po.UserPO;
import com.joykit.modular.user.service.impl.UserRoleServiceImpl;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UserRoleServiceImplTest {
    private static final AuthService.Identity ADMIN = new AuthService.Identity(9, "admin", "Admin", "WEB", Set.of("admin"));
    private static final AuthService.Identity ROOT = new AuthService.Identity(
            1, "root", "Root", "WEB", Set.of(AuthConstants.SUPER_ADMIN_ROLE));

    private final UserMapper userMapper = mock(UserMapper.class);
    private final UserRoleMapper userRoleMapper = mock(UserRoleMapper.class);
    private final AuthService auth = mock(AuthService.class);
    private final AuthorizationService authorization = mock(AuthorizationService.class);
    private final RoleDirectory roleDirectory = mock(RoleDirectory.class);
    private final UserRoleServiceImpl service = new UserRoleServiceImpl(
            userMapper, userRoleMapper, auth, authorization, roleDirectory);

    @BeforeEach
    void stubs() {
        UserPO user = new UserPO();
        user.setId(7L);
        when(userMapper.selectById(7L)).thenReturn(user);
        when(authorization.isSuperAdmin(ROOT.roles())).thenReturn(true);
    }

    @Test
    void assignWritesOnlyTheDifferenceAndEndsTheUsersSessions() {
        // 角色写在访问令牌里，旧令牌不会自己更新，所以有变化必须吊销会话
        when(userRoleMapper.selectRoleIds(7L)).thenReturn(List.of(5L));
        when(roleDirectory.findByIds(List.of(6L))).thenReturn(List.of(role(6L, "editor")));

        service.assign(7, List.of(6L), ADMIN);

        verify(userRoleMapper).deleteByRoleIds(7L, List.of(5L));
        verify(userRoleMapper).insertUserRoles(7L, List.of(6L));
        verify(auth).revokeSessions(7L);
    }

    @Test
    void submittingTheCurrentRolesChangesNothing() {
        when(userRoleMapper.selectRoleIds(7L)).thenReturn(List.of(5L, 6L));
        when(roleDirectory.findByIds(List.of(5L, 6L))).thenReturn(List.of(role(5L, "a"), role(6L, "b")));

        service.assign(7, List.of(6L, 5L), ADMIN);

        verify(userRoleMapper, never()).deleteByRoleIds(anyLong(), any());
        verify(userRoleMapper, never()).insertUserRoles(anyLong(), any());
        // 没有实际变化时不要把正在使用系统的用户踢下线
        verifyNoInteractions(auth);
    }

    @Test
    void emptyListRemovesEveryRole() {
        when(userRoleMapper.selectRoleIds(7L)).thenReturn(List.of(5L));

        service.assign(7, List.of(), ADMIN);

        verify(userRoleMapper).deleteByRoleIds(7L, List.of(5L));
        verify(userRoleMapper, never()).insertUserRoles(anyLong(), any());
        verify(auth).revokeSessions(7L);
    }

    @Test
    void onlySuperAdminCanHandOutTheSuperAdminRole() {
        // 否则任何有 user:assign 权限的人都能把这个角色分配给自己
        when(roleDirectory.findByIds(List.of(1000L))).thenReturn(List.of(role(1000L, AuthConstants.SUPER_ADMIN_ROLE)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.assign(7, List.of(1000L), ADMIN));

        assertEquals(BusinessException.Kind.FORBIDDEN, error.kind());
        verifyNoInteractions(userRoleMapper, auth);
    }

    @Test
    void superAdminCanHandOutTheSuperAdminRole() {
        when(roleDirectory.findByIds(List.of(1000L))).thenReturn(List.of(role(1000L, AuthConstants.SUPER_ADMIN_ROLE)));
        when(userRoleMapper.selectRoleIds(7L)).thenReturn(List.of());

        service.assign(7, List.of(1000L), ROOT);

        verify(userRoleMapper).insertUserRoles(7L, List.of(1000L));
    }

    @Test
    void unknownRolesAreRejectedBeforeWriting() {
        when(roleDirectory.findByIds(List.of(5L))).thenReturn(List.of());

        assertEquals(BusinessException.Kind.CONFLICT, assertThrows(BusinessException.class,
                () -> service.assign(7, List.of(5L), ADMIN)).kind());
        verifyNoInteractions(userRoleMapper, auth);
    }

    @Test
    void invalidInputIsRejectedBeforeReadingRoles() {
        assertEquals(BusinessException.Kind.VALIDATION, assertThrows(BusinessException.class,
                () -> service.assign(7, null, ADMIN)).kind());
        assertEquals(BusinessException.Kind.VALIDATION, assertThrows(BusinessException.class,
                () -> service.assign(7, LongStream.rangeClosed(1, 51).boxed().toList(), ADMIN)).kind());
        assertEquals(BusinessException.Kind.VALIDATION, assertThrows(BusinessException.class,
                () -> service.assign(7, List.of(-1L), ADMIN)).kind());
        verifyNoInteractions(userRoleMapper, roleDirectory);
    }

    @Test
    void missingUserIsReportedAsNotFound() {
        assertEquals(BusinessException.Kind.NOT_FOUND, assertThrows(BusinessException.class,
                () -> service.assign(8, List.of(5L), ADMIN)).kind());
        verifyNoInteractions(userRoleMapper, roleDirectory);
    }

    private static RoleVO role(long id, String code) {
        RoleVO role = new RoleVO();
        role.setId(id);
        role.setCode(code);
        role.setName(code);
        role.setStatus(1);
        return role;
    }
}
