package com.joykit.modular.role.po;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;
import lombok.Data;

@Data
@TableName("role")
public class RolePO {
    /** 主键，应用生成雪花 ID；数据库不自增 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    /** 角色编码，全局唯一，创建后不可修改（访问令牌和权限缓存都用它定位角色） */
    private String code;
    private String name;
    /** 描述允许清空，所以更新时为 null 也要写入 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;
    /** 1 启用，0 停用；停用的角色不参与鉴权 */
    private Integer status;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;
}
