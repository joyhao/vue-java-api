package com.joykit.modular.user.controller;

import com.joykit.common.annotation.DevOnlyMethod;
import com.joykit.common.annotation.RequirePermission;
import com.joykit.common.constants.ApiConstants;
import com.joykit.common.constants.Permissions;
import com.joykit.common.result.PageResult;
import com.joykit.common.result.Result;
import com.joykit.modular.auth.interceptor.AuthInterceptor;
import com.joykit.modular.role.vo.RoleVO;
import com.joykit.modular.user.docs.UserApiDocs;
import com.joykit.modular.user.dto.UserClearDTO;
import com.joykit.modular.user.dto.UserCreateDTO;
import com.joykit.modular.user.dto.UserIdsDTO;
import com.joykit.modular.user.dto.UserQueryDTO;
import com.joykit.modular.user.dto.UserRolesDTO;
import com.joykit.modular.user.dto.UserSaveDTO;
import com.joykit.modular.user.service.UserRoleService;
import com.joykit.modular.user.service.UserService;
import com.joykit.modular.user.vo.UserDeleteVO;
import com.joykit.modular.user.vo.UserVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "用户管理", description = "用户资料维护、分页查询、角色分配与删除管理")
@RestController
@RequiredArgsConstructor
@RequestMapping(ApiConstants.USER_PATH)
public class UserController {
    private final UserService userService;
    private final UserRoleService userRoleService;

    @Operation(summary = UserApiDocs.LIST_SUMMARY, description = UserApiDocs.LIST_DESCRIPTION)
    @PostMapping("/page")
    @RequirePermission(Permissions.USER_LIST)
    public Result<PageResult<UserVO>> list(@Valid @RequestBody UserQueryDTO dto) {
        return userService.findPage(dto);
    }

    @Operation(summary = UserApiDocs.GET_SUMMARY, description = UserApiDocs.GET_DESCRIPTION)
    @GetMapping("/{id}")
    @RequirePermission(Permissions.USER_LIST)
    public Result<UserVO> get(@Parameter(description = "用户 ID，必须为正整数", example = "1")
                              @PathVariable long id) {
        return userService.findById(id);
    }

    @Operation(summary = UserApiDocs.CREATE_SUMMARY, description = UserApiDocs.CREATE_DESCRIPTION)
    @PostMapping
    @RequirePermission(Permissions.USER_CREATE)
    public Result<UserVO> create(@Valid @RequestBody UserCreateDTO input) {
        return userService.create(input);
    }

    @Operation(summary = UserApiDocs.UPDATE_SUMMARY, description = UserApiDocs.UPDATE_DESCRIPTION)
    @PutMapping("/{id}")
    @RequirePermission(Permissions.USER_UPDATE)
    public Result<UserVO> update(
            @Parameter(description = "用户 ID，必须为正整数", example = "1") @PathVariable long id,
            @Valid @RequestBody UserSaveDTO input) {
        return userService.update(id, input);
    }

    @Operation(summary = UserApiDocs.DELETE_SUMMARY, description = UserApiDocs.DELETE_DESCRIPTION)
    @DeleteMapping("/{id}")
    @RequirePermission(Permissions.USER_DELETE)
    public Result<UserDeleteVO> delete(@Parameter(description = "用户 ID，必须为正整数", example = "1")
                                       @PathVariable long id) {
        return userService.delete(id);
    }

    @Operation(summary = UserApiDocs.BATCH_DELETE_SUMMARY, description = UserApiDocs.BATCH_DELETE_DESCRIPTION)
    @PostMapping("/batch-delete")
    @RequirePermission(Permissions.USER_DELETE)
    public Result<UserDeleteVO> deleteBatch(@Valid @RequestBody UserIdsDTO input) {
        return userService.deleteBatch(input.ids());
    }

    @Operation(summary = UserApiDocs.DELETE_ALL_SUMMARY, description = UserApiDocs.DELETE_ALL_DESCRIPTION)
    @PostMapping("/delete-all")
    @RequirePermission(Permissions.USER_DELETE)
    @DevOnlyMethod("清空整张用户表只用于本地造数后的清理，生产环境一律 403")
    public Result<UserDeleteVO> deleteAll(@Valid @RequestBody UserClearDTO input) {
        return userService.deleteAll(input.confirmation());
    }

    @Operation(summary = UserApiDocs.ROLES_SUMMARY, description = UserApiDocs.ROLES_DESCRIPTION)
    @GetMapping("/{id}/roles")
    // 分配角色前要先看到用户现有的角色：只持有 user:assign 的人也必须能拿到
    @RequirePermission({Permissions.USER_LIST, Permissions.USER_ASSIGN})
    public Result<List<RoleVO>> roles(@Parameter(description = "用户 ID，必须为正整数", example = "1")
                                     @PathVariable long id) {
        return userRoleService.findRoles(id);
    }

    @Operation(summary = UserApiDocs.ASSIGN_ROLES_SUMMARY, description = UserApiDocs.ASSIGN_ROLES_DESCRIPTION)
    @PutMapping("/{id}/roles")
    @RequirePermission(Permissions.USER_ASSIGN)
    public Result<List<RoleVO>> assignRoles(
            @Parameter(description = "用户 ID，必须为正整数", example = "1") @PathVariable long id,
            @Valid @RequestBody UserRolesDTO input,
            HttpServletRequest request) {
        return userRoleService.assign(id, input.roleIds(), AuthInterceptor.identity(request));
    }
}
