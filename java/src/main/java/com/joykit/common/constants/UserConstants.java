package com.joykit.common.constants;

/** 用户模块的查询与分页阈值，集中管理避免散落的魔法数字 */
public final class UserConstants {
    private UserConstants() {}

    /** 全部删除时每批行数，用来控制单个事务的大小和持锁时间 */
    public static final int DELETE_ALL_BATCH_SIZE = 5000;
    /** 深分页会让 OFFSET 扫过并丢弃前面所有行，页码超限直接拒绝。10 万页足够覆盖百万行 x 每页 20 条的场景 */
    public static final int MAX_PAGE_INDEX = 100_000;
    /** 每页条数上限 */
    public static final int MAX_PAGE_SIZE = 1000;
    /** trigram 索引能生效的最短关键词长度（字符数） */
    public static final int TRIGRAM_MIN_CHARS = 3;
    /** 短关键词搜索的单条语句超时毫秒数：这类搜索没有索引可用 */
    public static final int SHORT_KEYWORD_TIMEOUT_MS = 5_000;
}
