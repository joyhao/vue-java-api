package com.joykit.modular.user.dto;

import com.joykit.common.annotation.Trim;
import com.joykit.common.constants.AuthConstants;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * 后台新增用户：资料之外还要给出登录账号和初始密码。
 * 规则与自助注册完全一致，建出来的用户和注册用户是同一种数据，都能直接登录。
 */
@Getter
@Setter
@Schema(description = "新增用户：资料、登录账号与初始密码")
public class UserCreateDTO extends UserSaveDTO {

    @NotBlank(message = "请输入登录账号")
    @Pattern(regexp = AuthConstants.ACCOUNT_PATTERN, message = AuthConstants.ACCOUNT_MESSAGE)
    @Schema(description = "登录账号，忽略首尾空格和大小写后全局唯一；创建后不可修改", example = "zhangsan")
    @Trim
    private String account;

    @NotBlank(message = "请输入初始密码")
    @Size(min = AuthConstants.PASSWORD_MIN_LENGTH, max = AuthConstants.PASSWORD_MAX_LENGTH,
            message = "密码长度须为 8 到 128 位")
    @Schema(description = "初始密码，8 到 128 位；只保存哈希，请通过安全渠道交给用户", example = "Passw0rd!")
    private String password;
}
