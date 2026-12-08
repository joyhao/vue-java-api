package com.joykit.modular.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "为用户分配角色：传入完整的角色 ID 列表，传空列表表示清空")
public record UserRolesDTO(
        @NotNull(message = "请提交角色 ID 列表")
        @Size(max = 50, message = "一个用户最多分配 50 个角色")
        List<@NotNull @Positive Long> roleIds) { }
