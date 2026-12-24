package com.joykit.modular.image.vo;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "图片同步结果")
public record ImageSyncVO(
        @Schema(description = "扫描到的图片文件数") long scanned,
        @Schema(description = "新增记录数") long inserted,
        @Schema(description = "内容有变化而更新的记录数") long updated,
        @Schema(description = "清理的失效记录数") long removed,
        @Schema(description = "同步后库内总记录数") long total
) {
}
