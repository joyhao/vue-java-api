package com.joykit.modular.image.vo;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "图片文件信息")
public record ImageVO(
        @Schema(description = "图片 ID") String id,
        @Schema(description = "文件名称") String name,
        @Schema(description = "相对图片根目录的路径") String relativePath,
        @Schema(description = "图片文件的绝对路径") String absolutePath,
        @Schema(description = "文件大小（字节）") long size,
        @Schema(description = "像素宽度；读不出图片头时为 null") Integer width,
        @Schema(description = "像素高度；读不出图片头时为 null") Integer height,
        @Schema(description = "缩略图 HTTP 地址") String thumbnailUrl,
        @Schema(description = "原图 HTTP 地址，由本服务返回") String contentUrl,
        @Schema(description = "Nginx 静态托管的原图地址；未配置 app.image.public-base-url 时为 null，此时请使用 contentUrl")
        String publicUrl
) {
}
