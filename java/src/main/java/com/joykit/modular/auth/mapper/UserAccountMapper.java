package com.joykit.modular.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.joykit.modular.auth.po.UserAccountPO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface UserAccountMapper extends BaseMapper<UserAccountPO> {
}
