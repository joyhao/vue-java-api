# Joykit API

Vue 3 administration frontend backed by a Spring Boot modular monolith. PostgreSQL stores application data, Redis stores login sessions and shared rate-limit counters, and the optional video module uses FFmpeg tools to inspect local media.

## Architecture

```text
Browser
  └─ Vue 3 + TypeScript (vue/)
       └─ /api → Spring Boot REST API (java/)
                    ├─ auth and authorization
                    ├─ users, roles, permissions
                    ├─ videos (optional local-media feature)
                    ├─ PostgreSQL
                    └─ Redis (shared sessions and rate limits)
```

The backend is a modular monolith: business code is grouped by feature and uses controller, service, mapper, and DTO/VO layers. Authorization policy is separated from login/session handling. API instances can share the same PostgreSQL database and Redis service; every instance must use the same `JWT_SECRET` and compatible application configuration.

## Requirements

- Java 21 and Maven
- Node.js and npm
- PostgreSQL
- Redis (Docker Compose instructions below)
- FFmpeg and FFprobe only if using video scanning or thumbnails

## First-time setup

### 1. Start Redis

In PowerShell:

```powershell
Copy-Item deploy/redis/.env.example deploy/redis/.env
notepad deploy/redis/.env
docker volume create redis-data
Set-Location deploy/redis
docker compose up -d
Set-Location ../..
```

Set a strong `REDIS_PASSWORD` in `deploy/redis/.env`. The named volume is external, so create it once before the first `docker compose up`.

### 2. Configure the backend

Copy `java/application-local.example.yml` to `java/application-local.yml`, then set the database credentials, Redis password, JWT secret, and any video paths. The local file is ignored by Git. Both datasource URL settings should identify the configured application database.

Generate a base64 encoded random secret containing at least 32 bytes for `JWT_SECRET`. Use the same value on every backend instance. Keep production secrets in the deployment secret store, not in this repository.

The default profile imports `./application-local.yml` relative to the backend working directory. Start the backend from `java/`:

```powershell
Set-Location java
mvn spring-boot:run
```

The API listens on `http://localhost:9007`.

### 3. Prepare the database

Flyway is currently disabled in `java/src/main/resources/application.yml`. Apply the SQL files in `java/src/main/resources/db/migration/` in version order using your PostgreSQL migration process before starting the application. The RBAC migration documents the initial super-admin assignment step; complete that step for the intended administrator before exposing the management APIs.

For a new local database, this PowerShell example applies every checked-in migration in version order. Run it from the repository root and enter the PostgreSQL password when prompted. For an existing database, apply only migrations that have not already run; keep a record of applied versions.

```powershell
$env:PGHOST = "localhost"
$env:PGPORT = "5432"
$env:PGUSER = "postgres"
$env:PGDATABASE = "joykit"

Get-ChildItem "java/src/main/resources/db/migration/V*.sql" |
  Sort-Object { [int]([regex]::Match($_.Name, '^V(\d+)_').Groups[1].Value) } |
  ForEach-Object {
    psql -X -v ON_ERROR_STOP=1 -f $_.FullName
    if ($LASTEXITCODE -ne 0) { throw "Migration failed: $($_.Name)" }
  }
```

### 4. Start the frontend

In another PowerShell window:

```powershell
Set-Location vue
npm install
npm run start
```

Open the Vite URL shown in the terminal (normally `http://localhost:5173`). The development proxy forwards `/api` to `http://localhost:9007`. For another API origin, set `VITE_API_BASE_URL` in `vue/.env.local`.

## Production deployment

1. Build the backend with Java 21 and Maven, and build the frontend with `npm run build`.
2. Apply pending database migrations before routing traffic to the new backend version.
3. Set `SPRING_PROFILES_ACTIVE=prod` and provide the required environment variables through the runtime environment or a secret manager:
   - Database: `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, and `APP_DATASOURCE_POSTGRES_URL`.
   - Redis: `REDIS_HOST`, `REDIS_PORT`, and `REDIS_PASSWORD`; `REDIS_DATABASE` defaults to `0`.
   - Signing key: `JWT_SECRET`, containing the same Base64-encoded random secret of at least 32 bytes on every instance.
   - Video module startup settings: `APP_VIDEO_ROOT`, `APP_VIDEO_THUMBNAIL_DIRECTORY`, `APP_VIDEO_FFPROBE_EXECUTABLE`, `APP_VIDEO_FFMPEG_EXECUTABLE`, and `APP_VIDEO_PUBLIC_BASE_URL`.
4. Set the same `JWT_SECRET`, database, and Redis endpoint on all API instances. The shared Redis session state and atomic refresh-token rotation let requests reach any instance; sticky sessions are not required.
5. Keep the API behind HTTPS. The production profile sets `app.auth.refresh-cookie-secure=true`, so the refresh cookie remains `Secure` even when TLS terminates at a reverse proxy.
6. Install FFmpeg/FFprobe and point `APP_VIDEO_PUBLIC_BASE_URL` at the media-serving URL if you use video scanning or thumbnails. Configure the reverse proxy to serve the built frontend with SPA history fallback and forward `/api` to the backend.

For a single backend host, a typical release sequence is:

```powershell
# Build from the repository root
Set-Location java
mvn clean package
Set-Location ../vue
npm ci
npm run build
```

Publish `java/target/joykit-api-0.0.1-SNAPSHOT.jar` and `vue/dist/` to the deployment host. Apply pending SQL migrations before starting the new backend, then launch the jar with the production environment variables set:

```powershell
Set-Location java
java -jar target/joykit-api-0.0.1-SNAPSHOT.jar
```

In production, keep `application-local.yml` out of the release directory; the production profile receives its configuration from environment variables. Keep the reverse proxy and backend on a private network where possible, and allow browser traffic to the site over HTTPS.

## Useful commands

```powershell
# Backend tests and package
Set-Location java
mvn clean package

# Frontend type check and production build
Set-Location ../vue
npm run type-check
npm run build
```

## Notes

- Access tokens are held in frontend memory. Web refresh tokens use an HttpOnly cookie; APP clients receive the refresh token in the API response.
- Session checks and authorization permission lookups use shared infrastructure. If Redis is unavailable, authenticated requests fail closed and return service unavailable rather than accepting an unverified session. Anonymous login/register rate limits are stored in Redis when it is available and fail open during Redis outages.
- The video API is marked development-only by default; review that policy before enabling it in a production profile.
