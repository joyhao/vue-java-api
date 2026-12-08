package com.joykit.modular.auth.dto;

import com.joykit.common.constants.AuthConstants;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "注册参数")
public record RegisterDTO(
        @NotBlank @Pattern(regexp = AuthConstants.ACCOUNT_PATTERN, message = AuthConstants.ACCOUNT_MESSAGE) String account,
        @NotBlank @Size(min = AuthConstants.PASSWORD_MIN_LENGTH, max = AuthConstants.PASSWORD_MAX_LENGTH) String password,
        @NotBlank String confirmPassword
) {
    @Schema(hidden = true) // 只是校验用，不作为请求体字段出现在文档里
    @AssertTrue(message = "两次密码不一致")
    public boolean isPasswordConfirmed() {
        return password != null && password.equals(confirmPassword);
    }
}
