package com.joykit.modular.user.service;

import com.joykit.common.result.Result;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.role.vo.RoleVO;
import java.util.List;
import java.util.Map;

/** 用户与角色的分配关系 */
public interface UserRoleService {

    /** 用户的全部角色（含已停用的） */
    Result<List<RoleVO>> findRoles(long userId);

    /** 一次查出这些用户的角色，按用户 ID 分组；没有角色的用户不含在结果里 */
    Map<Long, List<RoleVO>> findRolesByUserIds(List<Long> userIds);

    /**
     * 用传入的完整列表替换用户的角色，返回替换后的角色。
     * 角色变更后该用户的会话会被吊销，需要重新登录才能拿到带新角色的令牌。
     */
    Result<List<RoleVO>> assign(long userId, List<Long> roleIds, AuthService.Identity operator);

    /** Used by the role module to enforce the user-role foreign-key rule before deletion. */
    boolean assignedToAnyRoleIds(List<Long> roleIds);
}
