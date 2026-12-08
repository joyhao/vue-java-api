package com.joykit.modular.auth.vo;

import com.joykit.modular.auth.service.AuthService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Set;

/**
 * 返回给前端的当前用户：身份 + 角色 + 实际拥有的权限编码。
 * 不含用户 ID（仅后端内部使用）。
 */
@Schema(description = "当前登录用户")
public record CurrentUserVO(
        @Schema(description = "登录账号") String account,
        @Schema(description = "显示名称") String name,
        @Schema(description = "客户端类型：WEB / APP") String clientType,
        @Schema(description = "启用中的角色编码") Set<String> roles,
        @Schema(description = "拥有的权限编码，例如 user:list；超级管理员为全部") Set<String> permissions) {

    public static CurrentUserVO of(AuthService.Identity user, Set<String> permissions) {
        return new CurrentUserVO(user.account(), user.name(), user.clientType(), Set.copyOf(user.roles()),
                Set.copyOf(permissions));
    }
}
