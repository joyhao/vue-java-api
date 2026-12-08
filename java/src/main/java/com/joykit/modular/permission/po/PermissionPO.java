package com.joykit.modular.permission.po;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;
import lombok.Data;

/** 功能（权限点）：code 是鉴权时使用的权限编码，例如 "user:list" */
@Data
@TableName("permission")
public class PermissionPO {
    /** 主键，应用生成雪花 ID；数据库不自增 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    /** 权限编码，全局唯一，创建后不可修改：接口上的 @RequirePermission 引用的就是它 */
    private String code;
    private String name;
    /** 描述允许清空，所以更新时为 null 也要写入 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;
    /** 1 启用，0 停用；停用的功能不参与鉴权，所有角色都失去它 */
    private Integer status;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;
}
