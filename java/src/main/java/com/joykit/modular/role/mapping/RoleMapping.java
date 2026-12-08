package com.joykit.modular.role.mapping;

import com.joykit.modular.role.dto.RoleCreateDTO;
import com.joykit.modular.role.dto.RoleUpdateDTO;
import com.joykit.modular.role.po.RolePO;
import com.joykit.modular.role.vo.RoleVO;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class RoleMapping {
    public RolePO createToPo(RoleCreateDTO dto) {
        RolePO po = new RolePO();
        po.setCode(dto.code().trim());
        po.setName(dto.name().trim());
        po.setDescription(trimToNull(dto.description()));
        po.setStatus(dto.status());
        return po;
    }

    public RolePO updateToPo(RoleUpdateDTO dto) {
        RolePO po = new RolePO();
        po.setName(dto.name().trim());
        po.setDescription(trimToNull(dto.description()));
        po.setStatus(dto.status());
        return po;
    }

    public RoleVO poToVo(RolePO po) {
        RoleVO vo = new RoleVO();
        vo.setId(po.getId());
        vo.setCode(po.getCode());
        vo.setName(po.getName());
        vo.setDescription(po.getDescription());
        vo.setStatus(po.getStatus());
        vo.setCreatedAt(po.getCreatedAt());
        vo.setUpdatedAt(po.getUpdatedAt());
        return vo;
    }

    public List<RoleVO> poToVo(List<RolePO> roles) {
        return roles.stream().map(this::poToVo).toList();
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
