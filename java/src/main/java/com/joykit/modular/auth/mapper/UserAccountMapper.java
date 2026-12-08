package com.joykit.modular.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.joykit.modular.auth.po.UserAccountPO;
import java.util.Locale;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface UserAccountMapper extends BaseMapper<UserAccountPO> {

    /** 账号在映射表里的形式。映射表以它为主键，所以账号忽略首尾空格和大小写后全局唯一 */
    static String key(String account) {
        return account.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 占用账号：登记“账号 → 用户”。注册和后台新建用户都走这里，保证两条路建出来的用户一样能登录。
     * 账号已被占用时抛 DuplicateKeyException，由调用方翻译成业务提示。
     */
    default int occupy(long userId, String account) {
        UserAccountPO po = new UserAccountPO();
        po.setAccountKey(key(account));
        po.setUserId(userId);
        return insert(po);
    }
}
