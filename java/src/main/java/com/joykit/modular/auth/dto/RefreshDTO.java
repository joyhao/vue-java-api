package com.joykit.modular.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "刷新凭证参数：APP 端把刷新令牌放这里，WEB 端走 Cookie 可不传")
public record RefreshDTO(
        @Size(max = 4096) String refreshToken) { }
