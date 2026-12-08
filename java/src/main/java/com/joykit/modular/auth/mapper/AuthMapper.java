package com.joykit.modular.auth.mapper;

import com.joykit.modular.user.po.UserPO;
import org.apache.ibatis.annotations.*;
import java.time.Instant;
import java.util.List;

@Mapper
public interface AuthMapper {
    /** 按账号查用户：子查询先从映射表拿 user_id，再按主键回 user 表取用户，全程走索引 */
    @Select("""
            SELECT * FROM "user"
            WHERE id = (
                SELECT user_id FROM user_account
                WHERE account_key = lower(#{account})
            )
            """)
    UserPO findByAccount(@Param("account") String account);

    @Select("SELECT * FROM \"user\" WHERE id=#{id} AND status=1")
    UserPO findEnabledUser(@Param("id") long id);

    @Update("UPDATE \"user\" SET last_login_at=#{time} WHERE id=#{id}")
    int updateLastLogin(@Param("id") long id, @Param("time") Instant time);

    /** 用户启用中的角色编码，签发令牌时写进去；user_role 主键以 user_id 开头，这里走索引 */
    @Select("""
            SELECT r.code FROM public.user_role ur
            JOIN public.role r ON r.id = ur.role_id AND r.status = 1
            WHERE ur.user_id = #{userId}
            """)
    List<String> selectRoleCodes(@Param("userId") long userId);
}
