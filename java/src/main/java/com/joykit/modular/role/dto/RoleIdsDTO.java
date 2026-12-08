package com.joykit.modular.role.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "批量删除角色的参数")
public record RoleIdsDTO(
        @NotEmpty(message = "请选择 1 到 100 个角色")
        @Size(max = 100, message = "一次最多删除 100 个角色")
        List<@NotNull @Positive Long> ids) { }
