package com.joykit.modular.image.docs;

public final class ImageApiDocs {
    private ImageApiDocs() {
    }

    public static final String LIST_SUMMARY = "分页查询图片";
    public static final String LIST_DESCRIPTION =
        "按文件名进行不区分大小写的包含查询，按文件名升序返回；分页参数 pageIndex 从 1 开始，pageSize 默认 10、最大 1000；withCount 为 false 时不统计总数，响应的 total 为 null；响应统一包含 code、message、data、timestamp，分页数据为 total、list。";

    public static final String SYNC_SUMMARY = "发起图片同步";
    public static final String SYNC_DESCRIPTION =
        "在后台扫描配置的图片目录（app.image.root），把新增和有变化的文件写入数据库，并移除磁盘上已不存在的记录。接口立即返回本次同步的编号，不等待扫描结束；进展可通过“查询图片同步状态”获取。同一时刻只能有一个同步在进行，重复发起返回 HTTP 409。";

    public static final String SYNC_STATE_SUMMARY = "查询图片同步状态";
    public static final String SYNC_STATE_DESCRIPTION =
        "返回最近一次同步的状态：data 为 {id, status, result, message}，status 为 RUNNING、DONE 或 FAILED；result 只在 DONE 时有值（字段为 scanned、inserted、updated、removed、total），message 只在 FAILED 时有值。服务启动后还没有同步过时 data 为 null。";

    public static final String THUMBNAIL_SUMMARY = "获取图片缩略图";
    public static final String THUMBNAIL_DESCRIPTION =
        "返回最长边不超过 480 像素的缩略图，首次访问时生成并缓存到磁盘；无法解码的格式（如 SVG、WebP）直接返回原文件。图片不存在返回 HTTP 404。";

    public static final String CONTENT_SUMMARY = "获取原图";
    public static final String CONTENT_DESCRIPTION =
        "由本服务返回图片原文件，用于未配置 Nginx 静态托管（app.image.public-base-url）的部署；已配置时请直接使用列表里的 publicUrl，不经过本服务。图片不存在或已被移走返回 HTTP 404。";
}
