package com.joykit.modular.auth.service.impl;

import org.mockito.Mockito;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 单元测试用的事务模板：不开真事务，直接执行回调 */
public final class TestTransactions {
    private TestTransactions() { }

    public static TransactionTemplate local() {
        return new TransactionTemplate(Mockito.mock(PlatformTransactionManager.class));
    }
}
