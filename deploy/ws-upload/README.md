# WebSocket 文件上传

## 启用

1. 手动执行 `java/src/main/resources/db/migration/V18__websocket_uploads.sql`。项目默认关闭 Flyway。
2. 在角色管理中分配 `ws_file:manage`。超级管理员直接拥有权限。
3. 打开工作台的「WebSocket 文件上传」，或访问 `/ws-uploads`。

合并后的文件存储在 `app.video.root/uploads/<任务ID>/file.扩展名`。临时分片默认保存在后端工作目录的 `data/ws-uploads`，可通过 `app.ws-upload.root` 修改。多实例部署应共享 PostgreSQL、Redis 和对应存储目录，文件系统须支持原子重命名。

~~~yaml
app:
  ws-upload:
    root: E:/joykit-ws-uploads
    cleanup-interval-ms: 60000
~~~

## 代理

开发环境的 Vite 已代理 `/ws`。生产环境将以下配置合并到 HTTPS 服务，保留现有的 `/api` 代理。浏览器连接须与页面同源。

~~~nginx
location = /ws/file-upload {
    access_log off;
    proxy_pass http://127.0.0.1:9007;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_set_header Host $http_host;
    proxy_read_timeout 1200s;
    proxy_send_timeout 1200s;
}
location ^~ /api/ws-uploads/download/ {
    access_log off;
    proxy_pass http://127.0.0.1:9007;
    proxy_set_header Host $http_host;
    proxy_read_timeout 3600s;
}
~~~

若公开视频目录映射到 `app.video.root`，请禁止直接访问其 `uploads` 子目录。按实际公开前缀配置，例如

~~~nginx
location ^~ /media/uploads/ {
    return 404;
}
~~~

WebSocket 文件通过带短期票据的下载接口访问。

握手使用 Redis 中 30 秒有效的一次性票据，需避免在代理日志中记录查询参数。下载票据有效期 10 分钟。生产环境使用 HTTPS 和 WSS。

## 对比方式

- 两个模块分别使用不同的数据表、目录、服务和前端逻辑。登录、权限框架和数据库基础设施共用。
- 每片 4 MiB。每文件可选择 1 至 6 条独立 WebSocket 连接，每条连接收到确认后发送下一片。页面显示已确认进度、速率和任务耗时。
- 文件指纹由分片 SHA-256 摘要顺序拼接后再次计算。关闭页面后，登录并选择原文件即可续传。新上传分片齐全后页面自动合并。已有的待合并记录可手动合并。
- 每个后端实例最多接受 36 个上传连接，磁盘处理线程为 4 个，等待队列最多 24 项。分片先并行写入临时文件，再短暂锁定任务记录提交。繁忙或断线时重试，超过次数后暂停任务。
- 清理每轮处理一个任务，最多尝试 3 次。取消任务清理成功后删除任务记录，已完成任务保留成品记录。失败后可在「清理异常」重试，具体原因查看服务日志。
- 比较时使用同一文件、相同文件及分片并发数和网络环境，分别记录总耗时、其他页面翻页延迟及服务端资源使用。
