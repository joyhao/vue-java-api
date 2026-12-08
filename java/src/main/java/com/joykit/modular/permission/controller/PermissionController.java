package com.joykit.modular.permission.controller;

import com.joykit.common.annotation.RequirePermission;
import com.joykit.common.constants.ApiConstants;
import com.joykit.common.constants.Permissions;
import com.joykit.common.result.DeleteCountVO;
import com.joykit.common.result.PageResult;
import com.joykit.common.result.Result;
import com.joykit.modular.permission.docs.PermissionApiDocs;
import com.joykit.modular.permission.dto.PermissionCreateDTO;
import com.joykit.modular.permission.dto.PermissionIdsDTO;
import com.joykit.modular.permission.dto.PermissionQueryDTO;
import com.joykit.modular.permission.dto.PermissionUpdateDTO;
import com.joykit.modular.permission.service.PermissionService;
import com.joykit.modular.permission.vo.PermissionVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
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

@Tag(name = "功能管理", description = "功能（权限点）的维护")
@RestController
@RequiredArgsConstructor
@RequestMapping(ApiConstants.PERMISSION_PATH)
public class PermissionController {
    private final PermissionService permissionService;

    @Operation(summary = PermissionApiDocs.PAGE_SUMMARY, description = PermissionApiDocs.PAGE_DESCRIPTION)
    @PostMapping("/page")
    @RequirePermission(Permissions.PERMISSION_LIST)
    public Result<PageResult<PermissionVO>> page(@Valid @RequestBody PermissionQueryDTO dto) {
        return permissionService.findPage(dto);
    }

    @Operation(summary = PermissionApiDocs.ALL_SUMMARY, description = PermissionApiDocs.ALL_DESCRIPTION)
    @GetMapping("/all")
    // 给角色分配权限时要用到功能列表：只持有 role:assign 的人也必须能拿到
    @RequirePermission({Permissions.PERMISSION_LIST, Permissions.ROLE_ASSIGN})
    public Result<List<PermissionVO>> all() {
        return permissionService.findAll();
    }

    @Operation(summary = PermissionApiDocs.GET_SUMMARY, description = PermissionApiDocs.GET_DESCRIPTION)
    @GetMapping("/{id}")
    @RequirePermission(Permissions.PERMISSION_LIST)
    public Result<PermissionVO> get(@Parameter(description = "功能 ID，必须为正整数", example = "1")
                                    @PathVariable long id) {
        return permissionService.findById(id);
    }

    @Operation(summary = PermissionApiDocs.CREATE_SUMMARY, description = PermissionApiDocs.CREATE_DESCRIPTION)
    @PostMapping
    @RequirePermission(Permissions.PERMISSION_CREATE)
    public Result<PermissionVO> create(@Valid @RequestBody PermissionCreateDTO input) {
        return permissionService.create(input);
    }

    @Operation(summary = PermissionApiDocs.UPDATE_SUMMARY, description = PermissionApiDocs.UPDATE_DESCRIPTION)
    @PutMapping("/{id}")
    @RequirePermission(Permissions.PERMISSION_UPDATE)
    public Result<PermissionVO> update(
            @Parameter(description = "功能 ID，必须为正整数", example = "1") @PathVariable long id,
            @Valid @RequestBody PermissionUpdateDTO input) {
        return permissionService.update(id, input);
    }

    @Operation(summary = PermissionApiDocs.DELETE_SUMMARY, description = PermissionApiDocs.DELETE_DESCRIPTION)
    @DeleteMapping("/{id}")
    @RequirePermission(Permissions.PERMISSION_DELETE)
    public Result<DeleteCountVO> delete(@Parameter(description = "功能 ID，必须为正整数", example = "1")
                                        @PathVariable long id) {
        return permissionService.delete(id);
    }

    @Operation(summary = PermissionApiDocs.BATCH_DELETE_SUMMARY, description = PermissionApiDocs.BATCH_DELETE_DESCRIPTION)
    @PostMapping("/batch-delete")
    @RequirePermission(Permissions.PERMISSION_DELETE)
    public Result<DeleteCountVO> deleteBatch(@Valid @RequestBody PermissionIdsDTO input) {
        return permissionService.deleteBatch(input.ids());
    }
}
