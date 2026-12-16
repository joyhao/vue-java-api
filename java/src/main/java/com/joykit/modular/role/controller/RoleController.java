package com.joykit.modular.role.controller;

import com.joykit.common.annotation.RequirePermission;
import com.joykit.common.constants.ApiConstants;
import com.joykit.common.constants.Permissions;
import com.joykit.common.result.DeleteCountVO;
import com.joykit.common.result.PageResult;
import com.joykit.common.result.Result;
import com.joykit.modular.auth.interceptor.AuthInterceptor;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.role.docs.RoleApiDocs;
import com.joykit.modular.role.dto.RoleCreateDTO;
import com.joykit.modular.role.dto.RoleIdsDTO;
import com.joykit.modular.role.dto.RolePermissionsDTO;
import com.joykit.modular.role.dto.RoleQueryDTO;
import com.joykit.modular.role.dto.RoleUpdateDTO;
import com.joykit.modular.role.service.RoleService;
import com.joykit.modular.role.vo.RoleVO;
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

import static com.joykit.modular.auth.interceptor.AuthInterceptor.identity;

@Tag(name = "角色管理", description = "角色的维护与功能权限分配")
@RestController
@RequiredArgsConstructor
@RequestMapping(ApiConstants.ROLE_PATH)
public class RoleController {
    private final RoleService roleService;

    @Operation(summary = RoleApiDocs.PAGE_SUMMARY, description = RoleApiDocs.PAGE_DESCRIPTION)
    @PostMapping("/page")
    @RequirePermission(Permissions.ROLE_LIST)
    public Result<PageResult<RoleVO>> page(@Valid @RequestBody RoleQueryDTO dto) {

        return roleService.findPage(dto);
    }

    @Operation(summary = RoleApiDocs.ALL_SUMMARY, description = RoleApiDocs.ALL_DESCRIPTION)
    @GetMapping("/all")
    // 分配角色时要用到角色列表：只持有 user:assign 的人也必须能拿到，否则弹窗打不开
    @RequirePermission({Permissions.ROLE_LIST, Permissions.USER_ASSIGN})
    public Result<List<RoleVO>> all() {
        return roleService.findAll();
    }

    @Operation(summary = RoleApiDocs.GET_SUMMARY, description = RoleApiDocs.GET_DESCRIPTION)
    @GetMapping("/{id}")
    @RequirePermission(Permissions.ROLE_LIST)
    public Result<RoleVO> get(@Parameter(description = "角色 ID，必须为正整数", example = "1")
                              @PathVariable long id) {
        return roleService.findById(id);
    }

    @Operation(summary = RoleApiDocs.CREATE_SUMMARY, description = RoleApiDocs.CREATE_DESCRIPTION)
    @PostMapping
    @RequirePermission(Permissions.ROLE_CREATE)
    public Result<RoleVO> create(@Valid @RequestBody RoleCreateDTO input) {

        return roleService.create(input);
    }

    @Operation(summary = RoleApiDocs.UPDATE_SUMMARY, description = RoleApiDocs.UPDATE_DESCRIPTION)
    @PutMapping("/{id}")
    @RequirePermission(Permissions.ROLE_UPDATE)
    public Result<RoleVO> update(
            @Parameter(description = "角色 ID，必须为正整数", example = "1") @PathVariable long id,
            @Valid @RequestBody RoleUpdateDTO input,
            HttpServletRequest request) {
        var identity = AuthInterceptor.identity(request);
        return roleService.update(id, input, identity);
    }

    @Operation(summary = RoleApiDocs.DELETE_SUMMARY, description = RoleApiDocs.DELETE_DESCRIPTION)
    @DeleteMapping("/{id}")
    @RequirePermission(Permissions.ROLE_DELETE)
    public Result<DeleteCountVO> delete(@Parameter(description = "角色 ID，必须为正整数", example = "1")
                                        @PathVariable long id,
                                        HttpServletRequest request) {
        return roleService.delete(id, identity(request));
    }

    @Operation(summary = RoleApiDocs.BATCH_DELETE_SUMMARY, description = RoleApiDocs.BATCH_DELETE_DESCRIPTION)
    @PostMapping("/batch-delete")
    @RequirePermission(Permissions.ROLE_DELETE)
    public Result<DeleteCountVO> deleteBatch(@Valid @RequestBody RoleIdsDTO input, HttpServletRequest request) {
        return roleService.deleteBatch(input.ids(), identity(request));
    }

    @Operation(summary = RoleApiDocs.PERMISSIONS_SUMMARY, description = RoleApiDocs.PERMISSIONS_DESCRIPTION)
    @GetMapping("/{id}/permissions")
    @RequirePermission({Permissions.ROLE_LIST, Permissions.ROLE_ASSIGN})
    public Result<List<String>> permissionIds(@Parameter(description = "角色 ID，必须为正整数", example = "1")
                                              @PathVariable long id) {
        return roleService.findPermissionIds(id);
    }

    @Operation(summary = RoleApiDocs.ASSIGN_SUMMARY, description = RoleApiDocs.ASSIGN_DESCRIPTION)
    @PutMapping("/{id}/permissions")
    @RequirePermission(Permissions.ROLE_ASSIGN)
    public Result<List<String>> assignPermissions(
            @Parameter(description = "角色 ID，必须为正整数", example = "1") @PathVariable long id,
            @Valid @RequestBody RolePermissionsDTO input,
            HttpServletRequest request) {
        return roleService.assignPermissions(id, input.permissionIds(), identity(request));
    }
}
