package com.joykit.common.util;

import java.sql.SQLException;
import org.springframework.dao.QueryTimeoutException;

/** 通用工具方法。 */
public final class Utils {
    /** PostgreSQL query_canceled：statement_timeout 或客户端取消都会返回这个 SQLSTATE。 */
    private static final String QUERY_CANCELED_SQL_STATE = "57014";

    private Utils() {
    }

    /**
     * “包含”模式：转义通配符，避免用户输入里的 “%” “_” 被当成通配符。
     * 使用时固定写 {@code ILIKE {0} ESCAPE '!'}，转义字符才生效。
     */
    public static String contains(String keyword) {
        return "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    /**
     * 判断异常链里是否包含查询超时/取消。Spring 不一定会把服务端的 statement_timeout
     * 翻译成 QueryTimeoutException，所以要沿异常链检查 SQLSTATE。
     */
    public static boolean isStatementTimeout(Throwable exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof QueryTimeoutException) return true;
            if (cause instanceof SQLException sql && QUERY_CANCELED_SQL_STATE.equals(sql.getSQLState())) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}
