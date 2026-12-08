package com.joykit.common.result;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "删除结果")
public record DeleteCountVO(@Schema(description = "实际删除的数量") int deletedCount) {
}
