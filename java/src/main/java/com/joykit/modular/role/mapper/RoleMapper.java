package com.joykit.modular.role.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.joykit.modular.role.po.RolePO;
import com.joykit.modular.role.po.RolePermissionCodePO;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface RoleMapper extends BaseMapper<RolePO> {

    /**
     * 角色 → 功能权限的全量映射，只含启用中的角色和启用中的功能，供授权策略读取。
     * role_permission 是很小的表，一条 SQL 全部取回，按角色编码分组后就是每个角色的权限集合。
     * role_permission 的主键以 role_id 开头、permission_id 上有索引，两个连接都走索引。
     */
    @Select("""
            SELECT r.code AS role_code, p.code AS permission_code
            FROM public.role_permission rp
            JOIN public.role r ON r.id = rp.role_id AND r.status = 1
            JOIN public.permission p ON p.id = rp.permission_id AND p.status = 1
            """)
    List<RolePermissionCodePO> selectRolePermissionCodes();

    @Select("SELECT EXISTS (SELECT 1 FROM public.role WHERE code = #{roleCode} AND status = 1)")
    boolean isEnabledRole(@org.apache.ibatis.annotations.Param("roleCode") String roleCode);
}
