---
name: ws-upload
description: 维护 vue-java-api 项目的 WebSocket 文件上传模块。适用于修改多文件及分片并发、断点续传、合并、进度通知、下载、清理、权限或部署配置。
---

# WebSocket 文件上传

先阅读当前工作区相关代码和用户要求，按需修改独立的 WS 上传模块。实现细节以当前代码为准。

## 代码入口

- 前端页面 `vue/src/views/WsUploadsView.vue`，路由和工作台入口位于 `vue/src/router/index.ts` 与 `vue/src/views/HomeView.vue`。
- 前端逻辑位于 `vue/src/ws-upload/`。`manager.ts` 管理任务和重试，`worker.ts` 处理校验与 WS 传输，`api.ts` 请求控制接口，`protocol.ts` 定义消息，`notifications.ts` 处理后台通知。
- 后端位于 `java/src/main/java/com/joykit/modular/wsupload/`。Controller 提供控制接口，Handler 处理帧，Service 管理分片与文件，Tickets 和 Handshake 管理握手。
- 数据表由 `java/src/main/resources/db/migration/V18__websocket_uploads.sql` 定义。部署说明位于 `deploy/ws-upload/README.md`。

## 修改时关注

- 用户要求的分片并发对应每文件多条独立 WS 连接。默认同时上传 5 个文件、每文件 3 条连接。进度按服务端 ACK 的字节数累计，页面同时显示总进度和各连接进度。
- 文件指纹是按顺序拼接各分片 SHA-256 原始摘要后再计算 SHA-256。续传需登录并重新选择原文件，校验指纹后跳过已登记分片。
- 新上传的分片齐全后自动合并。页面重新打开时不自动合并已有记录，待合并记录显示手动合并。合并成功才发送完成通知。
- 成品位于 `app.video.root/uploads/<任务ID>/file.扩展名`，临时分片位于 `app.ws-upload.root`，默认 `./data/ws-uploads`。保留两处存储的清理语义。
- 维护 `ws_file:manage` 权限、任务归属校验及 Redis 短期票据。不要将票据或访问令牌写入日志。公开视频代理须屏蔽上传目录的直接访问。
- 清理异常接口在进入对应标签、手动刷新或重试后调用。避免为文件记录页增加定时请求。
- 删除任务后先标记取消，后台清理文件和分片记录。清理成功须删除取消任务行，避免 `CANCELED` 且 `cleaned=true` 的记录长期堆积。清理失败保留任务供重试，已完成任务的成品记录保留。

涉及帧格式、存储、清理或部署时，阅读 [协议与运行说明](references/protocol.md)。

## 验证

根据修改范围运行 `vue` 目录的 `npm run build` 或 `java` 目录的 `mvn -DskipTests compile`。涉及协议时同时核对前后端。需要验证真实上传时，覆盖多文件、多连接、暂停续传、断线重试、合并失败和下载。数据库迁移与 Redis 清理只在用户授权的环境执行。
