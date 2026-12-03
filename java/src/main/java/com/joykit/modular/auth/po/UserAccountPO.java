package com.joykit.modular.auth.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;
import lombok.Data;

/** 账号映射：lower(account) -> user_id，主键保证账号忽略大小写全局唯一 */
@Data
@TableName("user_account")
public class UserAccountPO {
    /** 归一化后的账号（应用侧 lower），由应用提供而非数据库生成 */
    @TableId(type = IdType.INPUT)
    @TableField("account_key")
    private String accountKey;

    @TableField("user_id")
    private Long userId;

    /** 数据库默认值 CURRENT_TIMESTAMP，插入时不赋值 */
    @TableField(value = "created_at", insertStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NOT_NULL)
    private Instant createdAt;
}
