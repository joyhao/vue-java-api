package com.joykit.modular.user.service;

import com.joykit.common.result.Result;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.role.vo.RoleVO;
import java.util.List;

/** 用户与角色的分配关系 */
public interface UserRoleService {

    /** 用户的全部角色（含已停用的） */
    Result<List<RoleVO>> findRoles(long userId);

    /**
     * 用传入的完整列表替换用户的角色，返回替换后的角色。
     * 角色变更后该用户的会话会被吊销，需要重新登录才能拿到带新角色的令牌。
     */
    Result<List<RoleVO>> assign(long userId, List<Long> roleIds, AuthService.Identity operator);
}
