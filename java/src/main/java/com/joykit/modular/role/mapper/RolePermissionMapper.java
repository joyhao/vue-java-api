package com.joykit.modular.role.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 角色-功能关联表（复合主键 role_id + permission_id），只用自定义 SQL，不套 BaseMapper */
@Mapper
public interface RolePermissionMapper {

    @Select("SELECT permission_id FROM public.role_permission WHERE role_id = #{roleId}")
    List<Long> selectPermissionIds(@Param("roleId") long roleId);

    /** permissionIds 不能为空 */
    @Delete("""
            <script>
            DELETE FROM public.role_permission
            WHERE role_id = #{roleId} AND permission_id IN
            <foreach collection="permissionIds" item="permissionId" open="(" separator="," close=")">#{permissionId}</foreach>
            </script>
            """)
    int deleteByPermissionIds(@Param("roleId") long roleId, @Param("permissionIds") List<Long> permissionIds);

    /** permissionIds 不能为空；一条语句批量插入，created_at 用数据库默认值 */
    @Insert("""
            <script>
            INSERT INTO public.role_permission (role_id, permission_id) VALUES
            <foreach collection="permissionIds" item="permissionId" separator=",">(#{roleId}, #{permissionId})</foreach>
            </script>
            """)
    int insertRolePermissions(@Param("roleId") long roleId, @Param("permissionIds") List<Long> permissionIds);

    /** 有多少个角色引用了这个功能；role_permission_permission_id_idx 覆盖这次查询 */
    @Select("SELECT COUNT(*) FROM public.role_permission WHERE permission_id = #{permissionId}")
    long countByPermissionId(@Param("permissionId") long permissionId);

    /** permissionIds 不能为空 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM public.role_permission WHERE permission_id IN
            <foreach collection="permissionIds" item="permissionId" open="(" separator="," close=")">#{permissionId}</foreach>
            </script>
            """)
    long countByPermissionIds(@Param("permissionIds") List<Long> permissionIds);
}
