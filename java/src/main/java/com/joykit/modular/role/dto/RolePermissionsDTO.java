package com.joykit.modular.role.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "为角色分配功能权限：传入完整的功能 ID 列表，传空列表表示清空")
public record RolePermissionsDTO(
        @NotNull(message = "请提交功能 ID 列表")
        @Size(max = 500, message = "一个角色最多分配 500 个功能")
        List<@NotNull @Positive Long> permissionIds) { }
