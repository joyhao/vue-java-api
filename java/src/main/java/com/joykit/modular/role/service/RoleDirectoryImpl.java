package com.joykit.modular.role.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.joykit.modular.role.mapper.RoleMapper;
import com.joykit.modular.role.mapping.RoleMapping;
import com.joykit.modular.role.po.RolePO;
import com.joykit.modular.role.vo.RoleVO;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Owns persistence access for role lookups shared with other modules. */
@Service
@RequiredArgsConstructor
public class RoleDirectoryImpl implements RoleDirectory {
    private final RoleMapper roleMapper;
    private final RoleMapping roleMapping;

    @Override
    public List<RoleVO> findByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<RolePO> roles = roleMapper.selectList(
                new LambdaQueryWrapper<RolePO>().in(RolePO::getId, ids).orderByAsc(RolePO::getId));
        return roleMapping.poToVo(roles);
    }
}
