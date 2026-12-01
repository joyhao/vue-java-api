package com.joykit.modular.auth.mapper;

import com.joykit.modular.user.po.UserPO;
import org.apache.ibatis.annotations.*;
import java.time.Instant;

@Mapper
public interface AuthMapper {
    /** 按账号查用户：先查映射表拿 user_id，再回主键索引取用户，全程走索引 */
    @Select("""
            SELECT u.* FROM public.user_account a
            JOIN public."user" u ON u.id = a.user_id
            WHERE a.account_key = lower(#{account})
            """)
    UserPO findByAccount(@Param("account") String account);

    /** 注册时先占住账号：映射表主键冲突会抛 DuplicateKeyException（数据库级并发保护） */
    @Insert("INSERT INTO public.user_account(account_key, user_id) VALUES (lower(#{account}), #{userId})")
    int insertAccount(@Param("account") String account, @Param("userId") long userId);

    @Select("SELECT * FROM public.\"user\" WHERE id=#{id} AND status=1")
    UserPO findEnabledUser(@Param("id") long id);

    @Update("UPDATE public.\"user\" SET last_login_at=#{time} WHERE id=#{id}")
    int updateLastLogin(@Param("id") long id, @Param("time") Instant time);
}
