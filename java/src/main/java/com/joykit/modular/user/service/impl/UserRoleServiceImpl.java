package com.joykit.modular.user.service.impl;

import com.joykit.common.constants.AuthConstants;
import com.joykit.common.exception.BusinessException;
import com.joykit.common.exception.DatabaseWrites;
import com.joykit.common.result.Result;
import com.joykit.modular.authorization.service.AuthorizationService;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.role.service.RoleDirectory;
import com.joykit.modular.role.vo.RoleVO;
import com.joykit.modular.user.mapper.UserMapper;
import com.joykit.modular.user.mapper.UserRoleMapper;
import com.joykit.modular.user.po.UserPO;
import com.joykit.modular.user.po.UserRoleRef;
import com.joykit.modular.user.service.UserRoleService;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserRoleServiceImpl implements UserRoleService {
    private static final int MAX_ROLES_PER_USER = 50;

    private final UserMapper userMapper;
    private final UserRoleMapper userRoleMapper;
    private final AuthService auth;
    private final AuthorizationService authorization;
    private final RoleDirectory roleDirectory;

    @Override
    @Transactional(readOnly = true)
    public Result<List<RoleVO>> findRoles(long userId) {
        requireUser(userId);
        return Result.success(roleDirectory.findByIds(userRoleMapper.selectRoleIds(userId)));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, List<RoleVO>> findRolesByUserIds(List<Long> userIds) {

        if (userIds == null || userIds.isEmpty()) return Map.of();

        List<UserRoleRef> refs = userRoleMapper.selectRoleRefs(userIds);
        List<Long> roleIds = refs.stream().map(UserRoleRef::roleId).distinct().toList();
        if (roleIds.isEmpty()) return Map.of();
        Map<Long, RoleVO> rolesById = new HashMap<>();
        for (RoleVO role : roleDirectory.findByIds(roleIds)) rolesById.put(role.getId(), role);
        Map<Long, List<RoleVO>> result = new HashMap<>();
        for (UserRoleRef ref : refs) {
            RoleVO role = rolesById.get(ref.roleId());
            if (role != null) {
                result.computeIfAbsent(ref.userId(), key -> new java.util.ArrayList<>()).add(role);
            }
        }
        return result;
    }

    @Override
    @Transactional
    public Result<List<RoleVO>> assign(long userId, List<Long> roleIds, AuthService.Identity operator) {
        requireUser(userId);
        if (roleIds == null || roleIds.size() > MAX_ROLES_PER_USER) {
            throw new BusinessException(BusinessException.Kind.VALIDATION, "一个用户最多分配 " + MAX_ROLES_PER_USER + " 个角色");
        }
        roleIds.forEach(UserRoleServiceImpl::validateId);
        List<Long> wanted = roleIds.stream().distinct().sorted().toList();
        if (!wanted.isEmpty()) {
            List<RoleVO> roles = roleDirectory.findByIds(wanted);
            // 先确认角色都存在，否则外键报错只能给出一句笼统的提示
            if (roles.size() != wanted.size()) {
                throw new BusinessException(BusinessException.Kind.CONFLICT, "包含不存在的角色，请刷新后重试");
            }
            // 超级管理员角色只能由超级管理员分配：否则任何有 user:assign 权限的人都能把它分配给自己
            if (roles.stream().anyMatch(role -> AuthConstants.SUPER_ADMIN_ROLE.equals(role.getCode()))
                    && !authorization.isSuperAdmin(operator.roles())) {
                throw new BusinessException(BusinessException.Kind.FORBIDDEN, "只有超级管理员才能分配超级管理员角色");
            }
        }

        // 只写差异：没动的关联不删不插，两条语句完成替换
        Set<Long> current = new HashSet<>(userRoleMapper.selectRoleIds(userId));
        List<Long> toRemove = current.stream().filter(roleId -> !wanted.contains(roleId)).toList();
        List<Long> toAdd = wanted.stream().filter(roleId -> !current.contains(roleId)).toList();
        if (!toRemove.isEmpty()) userRoleMapper.deleteByRoleIds(userId, toRemove);
        if (!toAdd.isEmpty()) DatabaseWrites.write("角色分配冲突，请刷新后重试",
                () -> userRoleMapper.insertUserRoles(userId, toAdd));
        // 角色写在访问令牌里，旧令牌不会自己更新：吊销这个用户的会话，让他重新登录拿到带新角色的令牌。
        // 没有实际变化时（提交的列表和现有的一致）不打扰用户。
        if (!toRemove.isEmpty() || !toAdd.isEmpty()) auth.revokeSessions(userId);
        return Result.success(roleDirectory.findByIds(userRoleMapper.selectRoleIds(userId)));
    }

    private void requireUser(long userId) {
        validateId(userId);
        UserPO user = userMapper.selectById(userId);
        if (user == null) throw new BusinessException(BusinessException.Kind.NOT_FOUND, "用户不存在或已被删除");
    }

    @Override
    @Transactional(readOnly = true)
    public boolean assignedToAnyRoleIds(List<Long> roleIds) {
        return roleIds != null && !roleIds.isEmpty() && userRoleMapper.countByRoleIds(roleIds) > 0;
    }

    private static void validateId(Long id) {
        if (id == null || id < 1) {
            throw new BusinessException(BusinessException.Kind.VALIDATION, "ID 必须是正整数");
        }
    }
}
