package com.joykit.modular.auth.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.joykit.modular.auth.po.UserAccountPO;
import java.sql.SQLException;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.defaults.DefaultSqlSession;
import org.junit.jupiter.api.Test;

/**
 * occupy 是 mapper 接口上的默认方法。用真实的 MyBatis 代理（不连数据库）确认它会被代理正确执行、
 * 最终落到 insert 语句上——mock 测不出这一点，而注册和后台新建用户都依赖它。
 */
class UserAccountMapperTest {

    @Test
    void occupyReachesTheInsertStatementThroughTheRealProxy() throws SQLException {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.addMapper(UserAccountMapper.class);
        Executor executor = mock(Executor.class);
        UserAccountMapper mapper = new DefaultSqlSession(configuration, executor, false)
                .getMapper(UserAccountMapper.class);

        mapper.occupy(42L, "  ZhangSan ");

        String insert = UserAccountMapper.class.getName() + ".insert";
        MappedStatement statement = configuration.getMappedStatement(insert);
        // 登录按小写账号查映射表，所以登记的键必须和 UserAccountMapper.key 一致
        var written = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(executor).update(eq(statement), written.capture());
        assertEquals("zhangsan", ((UserAccountPO) written.getValue()).getAccountKey());
        assertEquals(42L, ((UserAccountPO) written.getValue()).getUserId());
    }

    @Test
    void keyIgnoresCaseAndSurroundingSpaces() {
        assertEquals("zhang_san", UserAccountMapper.key(" Zhang_San\n"));
    }
}
