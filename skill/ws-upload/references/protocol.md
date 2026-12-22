# 协议与运行说明

## 传输链路

1. Worker 按 4 MiB 分片计算 SHA-256，文件指纹为各分片原始摘要按序拼接后再计算的 SHA-256，使用小写十六进制表示。
2. 前端通过 `/api/ws-uploads` 创建任务。续传时先重新选择文件并比对大小和指纹，读取服务端返回的 `uploadedParts`。
3. 每条连接通过 `POST /api/ws-uploads/{id}/socket-ticket` 获取票据，连接 `/ws/file-upload?ticket=...`。票据在 Redis 中有效 30 秒，握手时消费。握手验证用户、权限和任务归属，长连接定期复核身份。
4. 服务端发送 `ready`。二进制帧依次为 4 字节大端分片序号、32 字节 SHA-256 原始摘要、分片内容。序号从 0 开始。服务端校验并登记后返回 `{"type":"ack","index":序号}`。
5. Worker 将分片按连接数取模分配，每条 WS 等待当前分片 ACK 后继续发送。进度以已确认字节为准，最后一片可能不足 4 MiB。
6. 分片齐全后，前端通过单独的 WS 发送文本 `complete`。服务端合并并校验文件指纹，成功返回 `completed`。页面重新打开时已有待合并任务显示手动合并。

改动帧格式、分片大小或指纹算法时，同时检查 Worker、Java Handler、Service 和数据库中已有任务的兼容性。业务失败与连接中断有不同的重试路径。

## 存储与清理

- `ws_upload_session` 保存任务、归属、状态与过期时间，`ws_upload_part` 保存已登记分片序号和摘要。任务状态为 `UPLOADING`、`COMPLETED`、`CANCELED`。
- 临时分片位于 `app.ws-upload.root/<任务ID>/parts/`，写入前使用同根目录的 `.incoming/` 暂存。写盘后短暂锁定任务记录，再提交分片元数据。
- 成品写入 `app.video.root/uploads/<任务ID>/file.扩展名`。下载兼容旧任务的 `<临时根目录>/<任务ID>/content`。
- 后台清理由调度器和独立执行器处理。过期任务转为取消，已完成任务保留成品并清理分片。取消任务清理对应目录成功后删除任务记录，失败达到 3 次后在清理异常标签中重试。
- 下载先通过 `POST /api/ws-uploads/{id}/download-ticket` 获取短期票据，再访问 `/api/ws-uploads/download/{ticket}`。票据有效 10 分钟。

## 部署和排查

- 参考 `deploy/ws-upload/README.md` 配置 Nginx 升级头、HTTPS/WSS 和下载代理。代理日志应避开票据，公开视频目录应屏蔽 `uploads`。
- Vite 的 WS 代理使用 `/ws/` 前缀，避免误拦截 SPA 页面 `/ws-uploads`。
- `ws_file:manage` 控制访问。数据库迁移默认关闭 Flyway，按部署环境执行尚未应用的迁移。避免在未授权环境运行迁移。
- 单实例连接上限为 36，磁盘执行器为 4 线程和 24 个等待项。遇到繁忙或断线，检查连接数、队列、磁盘和日志。前端对可重试的连接故障有限重试。
