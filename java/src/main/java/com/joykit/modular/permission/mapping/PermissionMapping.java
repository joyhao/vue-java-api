package com.joykit.modular.permission.mapping;

import com.joykit.modular.permission.dto.PermissionCreateDTO;
import com.joykit.modular.permission.dto.PermissionUpdateDTO;
import com.joykit.modular.permission.po.PermissionPO;
import com.joykit.modular.permission.vo.PermissionVO;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class PermissionMapping {
    public PermissionPO createToPo(PermissionCreateDTO dto) {
        PermissionPO po = new PermissionPO();
        po.setCode(dto.code().trim());
        po.setName(dto.name().trim());
        po.setDescription(trimToNull(dto.description()));
        po.setStatus(dto.status());
        return po;
    }

    public PermissionPO updateToPo(PermissionUpdateDTO dto) {
        PermissionPO po = new PermissionPO();
        po.setName(dto.name().trim());
        po.setDescription(trimToNull(dto.description()));
        po.setStatus(dto.status());
        return po;
    }

    public PermissionVO poToVo(PermissionPO po) {
        PermissionVO vo = new PermissionVO();
        vo.setId(po.getId());
        vo.setCode(po.getCode());
        vo.setName(po.getName());
        vo.setDescription(po.getDescription());
        vo.setStatus(po.getStatus());
        vo.setCreatedAt(po.getCreatedAt());
        vo.setUpdatedAt(po.getUpdatedAt());
        return vo;
    }

    public List<PermissionVO> poToVo(List<PermissionPO> permissions) {
        return permissions.stream().map(this::poToVo).toList();
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
