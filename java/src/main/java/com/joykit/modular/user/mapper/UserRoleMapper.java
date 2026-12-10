package com.joykit.modular.user.mapper;

import com.joykit.modular.role.po.RolePO;
import com.joykit.modular.user.po.UserRoleRef;
import java.util.List;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 用户-角色关联表（复合主键 user_id + role_id），只用自定义 SQL，不套 BaseMapper */
@Mapper
public interface UserRoleMapper {

    @Select("SELECT role_id FROM public.user_role WHERE user_id = #{userId}")
    List<Long> selectRoleIds(@Param("userId") long userId);

    /** 用户的全部角色（含已停用的，由前端标出来）；user_role 主键以 user_id 开头，按主键回表取角色 */
    @Select("""
            SELECT r.* FROM public.user_role ur
            JOIN public.role r ON r.id = ur.role_id
            WHERE ur.user_id = #{userId}
            ORDER BY r.id
            """)
    List<RolePO> selectRoles(@Param("userId") long userId);

    /** 批量取本页用户的角色关联；userIds 不能为空，一次 SQL 避免逐用户查询 */
    @Select("""
            <script>
            SELECT user_id AS userId, role_id AS roleId
            FROM public.user_role
            WHERE user_id IN
            <foreach collection="userIds" item="userId" open="(" separator="," close=")">#{userId}</foreach>
            ORDER BY user_id, role_id
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "userId", javaType = long.class),
            @Arg(column = "roleId", javaType = long.class)
    })
    List<UserRoleRef> selectRoleRefs(@Param("userIds") List<Long> userIds);

    /** roleIds 不能为空 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM public.user_role WHERE role_id IN
            <foreach collection="roleIds" item="roleId" open="(" separator="," close=")">#{roleId}</foreach>
            </script>
            """)
    long countByRoleIds(@Param("roleIds") List<Long> roleIds);

    /** roleIds 不能为空 */
    @Delete("""
            <script>
            DELETE FROM public.user_role WHERE user_id = #{userId} AND role_id IN
            <foreach collection="roleIds" item="roleId" open="(" separator="," close=")">#{roleId}</foreach>
            </script>
            """)
    int deleteByRoleIds(@Param("userId") long userId, @Param("roleIds") List<Long> roleIds);

    /** roleIds 不能为空；一条语句批量插入，created_at 用数据库默认值 */
    @Insert("""
            <script>
            INSERT INTO public.user_role (user_id, role_id) VALUES
            <foreach collection="roleIds" item="roleId" separator=",">(#{userId}, #{roleId})</foreach>
            </script>
            """)
    int insertUserRoles(@Param("userId") long userId, @Param("roleIds") List<Long> roleIds);
}
