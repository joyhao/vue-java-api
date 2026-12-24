package com.joykit.modular.image.po;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;
import lombok.Data;

@Data
@TableName("image")
public class ImagePO {
    @TableId(type = IdType.INPUT)
    private String id;
    private String name;
    @TableField("relative_path")
    private String relativePath;
    @TableField("file_size")
    private Long fileSize;
    private Integer width;
    private Integer height;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;
    @TableField("synced_at")
    private Instant syncedAt;
}
