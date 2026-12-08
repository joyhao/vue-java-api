package com.joykit.modular.permission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 修改功能：编码创建后不可修改，所以这里没有 code */
@Schema(description = "修改功能")
public record PermissionUpdateDTO(
        @NotBlank(message = "请输入功能名称")
        @Size(max = 100, message = "功能名称最多 100 字")
        String name,

        @Size(max = 500, message = "功能描述最多 500 字")
        String description,

        @NotNull(message = "请选择功能状态")
        @Min(0)
        @Max(1)
        Integer status) { }
