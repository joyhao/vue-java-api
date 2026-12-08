package com.joykit.modular.role.service;

import com.joykit.common.result.DeleteCountVO;
import com.joykit.common.result.PageResult;
import com.joykit.common.result.Result;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.role.dto.RoleCreateDTO;
import com.joykit.modular.role.dto.RoleQueryDTO;
import com.joykit.modular.role.dto.RoleUpdateDTO;
import com.joykit.modular.role.vo.RoleVO;
import java.util.List;

public interface RoleService {
    Result<PageResult<RoleVO>> findPage(RoleQueryDTO dto);

    /** 全部角色（含停用的），用于下拉选择 */
    Result<List<RoleVO>> findAll();

    Result<RoleVO> findById(long id);

    Result<RoleVO> create(RoleCreateDTO dto);

    /** operator 是当前登录用户：超级管理员角色只允许超级管理员修改 */
    Result<RoleVO> update(long id, RoleUpdateDTO dto, AuthService.Identity operator);

    /** 已分配给用户的角色不能删除；删除后其功能关联由数据库级联清理 */
    Result<DeleteCountVO> delete(long id, AuthService.Identity operator);

    Result<DeleteCountVO> deleteBatch(List<Long> ids, AuthService.Identity operator);

    /** 角色当前拥有的功能 ID（字符串形式的雪花 ID） */
    Result<List<String>> findPermissionIds(long roleId);

    /** 用传入的完整列表替换角色的功能权限，返回替换后的功能 ID */
    Result<List<String>> assignPermissions(long roleId, List<Long> permissionIds, AuthService.Identity operator);
}
