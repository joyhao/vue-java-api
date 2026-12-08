package com.joykit.modular.permission.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import lombok.Data;

@Data
@Schema(description = "功能（权限点）信息")
public class PermissionVO {
    /** 雪花 ID 超出 JS 安全整数范围，按字符串返回 */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    @Schema(description = "权限编码，例如 user:list")
    private String code;
    private String name;
    private String description;
    @Schema(description = "1 启用，0 停用")
    private Integer status;
    private Instant createdAt;
    private Instant updatedAt;
}
