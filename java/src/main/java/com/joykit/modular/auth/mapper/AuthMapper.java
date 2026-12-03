package com.joykit.modular.auth.mapper;

import com.joykit.modular.user.po.UserPO;
import org.apache.ibatis.annotations.*;
import java.time.Instant;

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
}
