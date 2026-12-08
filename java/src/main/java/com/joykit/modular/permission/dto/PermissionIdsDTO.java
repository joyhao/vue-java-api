package com.joykit.modular.permission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "批量删除功能的参数")
public record PermissionIdsDTO(
        @NotEmpty(message = "请选择 1 到 100 个功能")
        @Size(max = 100, message = "一次最多删除 100 个功能")
        List<@NotNull @Positive Long> ids) { }
