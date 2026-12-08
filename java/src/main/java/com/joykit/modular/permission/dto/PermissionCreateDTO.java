package com.joykit.modular.permission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "新增功能")
public record PermissionCreateDTO(
        @NotBlank(message = "请输入权限编码")
        @Pattern(regexp = "^[a-z][a-z0-9_]*(:[a-z][a-z0-9_]*)*$",
                message = "权限编码格式为“模块:动作”，只能包含小写字母、数字、下划线，用冒号分段")
        @Size(max = 128, message = "权限编码最多 128 个字符")
        String code,

        @NotBlank(message = "请输入功能名称")
        @Size(max = 100, message = "功能名称最多 100 字")
        String name,

        @Size(max = 500, message = "功能描述最多 500 字")
        String description,

        @NotNull(message = "请选择功能状态")
        @Min(0)
        @Max(1)
        Integer status) { }
