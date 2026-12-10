package com.joykit.modular.user.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.joykit.modular.role.vo.RoleVO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import lombok.Data;

@Data
@Schema(description = "用户展示信息")
public class UserVO {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    @Schema(description = "登录账号")
    private String account;
    private String name;
    private String avatarUrl;
    private String email;
    private String phone;
    private Integer status;
    private Instant createdAt;
    private Instant updatedAt;
    /** 当前角色，仅用户分页接口填充；含已停用的角色，由前端标出来 */
    private List<RoleVO> roles;
}
