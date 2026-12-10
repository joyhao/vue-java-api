package com.joykit.common.util;

/** 通用工具方法。 */
public final class Utils {
    private Utils() {
    }

    /**
     * “包含”模式：转义通配符，避免用户输入里的 “%” “_” 被当成通配符。
     * 使用时固定写 {@code ILIKE {0} ESCAPE '!'}，转义字符才生效。
     */
    public static String contains(String keyword) {
        return "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
