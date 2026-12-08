package com.joykit.modular.permission.dto;

import com.joykit.common.result.PageParams;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "功能分页查询条件")
public class PermissionQueryDTO extends PageParams {
    @Schema(
            description = "是否统计总记录数。仅切换页码、总数已知时传 false 可省去一次统计；为 false 时响应的 total 为 null",
            defaultValue = "true")
    private Boolean withCount;

    @Schema(description = "按状态过滤：1 启用，0 停用；不传表示全部", allowableValues = {"0", "1"})
    @Min(0)
    @Max(1)
    private Integer status;
}
