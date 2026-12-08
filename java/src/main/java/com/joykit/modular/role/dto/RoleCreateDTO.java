package com.joykit.modular.role.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "新增角色")
public record RoleCreateDTO(
        @NotBlank(message = "请输入角色编码")
        @Pattern(regexp = "^[a-z][a-z0-9_]*$", message = "角色编码须以小写字母开头，只能包含小写字母、数字和下划线")
        @Size(max = 64, message = "角色编码最多 64 个字符")
        String code,

        @NotBlank(message = "请输入角色名称")
        @Size(max = 100, message = "角色名称最多 100 字")
        String name,

        @Size(max = 500, message = "角色描述最多 500 字")
        String description,

        @NotNull(message = "请选择角色状态")
        @Min(0)
        @Max(1)
        Integer status) { }
