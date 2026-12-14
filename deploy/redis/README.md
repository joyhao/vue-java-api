# Redis 部署说明（deploy/redis）

后端的登录会话、限流计数存在 Redis 里（`RedisSessions` / `LoginRateLimiter`）。
Redis 跑在 Docker Desktop（WSL2 后端）的容器中，Windows 侧通过 `localhost:6379` 访问。

## 首次部署 / 在新机器上重建

```bash
cd deploy/redis
cp .env.example .env      # 编辑 .env，填入 REDIS_PASSWORD
docker compose up -d
```

- 数据存在名为 `redis-data` 的 docker 卷里（AOF 持久化 everysec），容器可以随时重建，会话不丢。
- `docker compose up -d` 会复用已存在的 `redis-data` 卷；只有卷被删（`docker volume rm`）才会丢数据。

## 重启行为（本机休眠 / WSL 重启 / 重启电脑）

| 场景 | 结果 |
|---|---|
| 本机休眠、睡眠后唤醒 | Docker Desktop 未退出：容器继续运行或随引擎恢复，会话保留 |
| WSL 重启（`wsl --shutdown`） | Docker Desktop 若在运行：容器按 `unless-stopped` 自动拉起，数据从卷恢复 |
| 重启电脑 / 注销 | Docker Desktop 不自启（本项目选择不开机自启）：需手动启动 Docker Desktop，容器随之自动拉起（无需再手动 compose），数据从卷恢复 |
| Docker Desktop 被手动退出 | 容器不会自动重启（unless-stopped 的语义），需手动 `docker compose up -d` |

登录会话的 TTL 是 7 天（`AuthConstants.REFRESH_TOKEN_TTL`），数据在卷里，Redis 恢复后
会话原样回来，TTL 按真实时间继续倒数、不重置（停机时间也计入这 7 天）。
Redis 不在运行的时段：已登录用户的 access token（30 分钟有效）仍能正常调用接口
（`AuthServiceImpl` 验签后查不到会话，进入降级窗口只验凭证）；
登录和刷新会失败并返回 503（会话写不进 Redis），注册不受影响（限流 fail-open，只写数据库）。
所以重启电脑后的关键是及时手动启动 Docker Desktop。

## Windows 侧设置

- 本项目**不开机自启** Docker Desktop：重启电脑后登录、刷新会失败（Redis 不在运行），
  已登录用户在 access token 有效期内（30 分钟）不受影响。
  重启后先手动启动 Docker Desktop，容器会自动拉起，无需手动 compose。
- Docker Desktop 当前配置（`%APPDATA%\Docker\settings-store.json` 的 `AutoStart` 为 false）
  与注册表 Run 键的启动项并存时，以设置界面的实际开关为准；想改为自启就在
  设置里打开 "Start Docker Desktop when you sign in"。

## 与后端配置的对应

`java/application-local.yml` 默认连接 `localhost:6379`，密码取 `REDIS_PASSWORD` 环境变量
（本地文件里已有默认值）。本目录的 `.env` 只给 compose 用，两处保持一致即可。
