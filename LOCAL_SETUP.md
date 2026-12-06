# Run the API locally on Windows

Use JDK 21 and Docker Desktop with Linux containers. Keep the API and infra
repositories next to each other under the same workspace directory.

## Prepare PostgreSQL

The infra repository contains `compose.local.yaml`. Its untracked `.env` contains
the database name, username, password, and host port. The default host port is
15432 and the container uses PostgreSQL 17.

From the infra repository, start PostgreSQL and wait for its health check:

```powershell
Set-Location D:\MasterEnglish\masterenglish-infra
docker compose --env-file .env -f compose.local.yaml up -d --wait --wait-timeout 120
```

## Run the API

From the API repository, activate the local profile:

```powershell
Set-Location D:\MasterEnglish\masterenglish-api
.\gradlew.bat bootRun --args="--spring.profiles.active=local"
```

The local profile reads the same `.env` as Compose, using Spring's properties
file import support. No password is stored in application source files. If the
infra repository is elsewhere, set `MASTERENGLISH_LOCAL_ENV` to the absolute
path of its `.env` file before running the command.

Flyway applies migrations from `src/main/resources/db/migration`. The initial
migration creates only the internal Modulith event publication registry.
Hibernate validates the schema; it does not create or update tables.

The server listens on `127.0.0.1:8080`. Authentication and business endpoints
are configured in subsequent implementation steps.

Gradle configures the API and test JVMs to use UTC. When running the main class
directly from an IDE, set the VM option `-Duser.timezone=UTC` and activate the
`local` Spring profile. When running a packaged jar, use:

```powershell
java -Duser.timezone=UTC -jar build/libs/masterenglish-api-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
```

## Use Redis for login and OTP rate limits

From the API repository, start the optional Redis service:

```powershell
docker compose --env-file .env -f compose.local.yaml --profile redis up -d --wait redis
```

Add `AUTH_RATE_LIMIT_BACKEND=redis` to the backend `.env` and restart the API.
The default URL is `redis://127.0.0.1:16379`. Override
`AUTH_RATE_LIMIT_REDIS_URL` when the API and Redis use a different address.
`AUTH_RATE_LIMIT_REDIS_TIMEOUT_MS` defaults to 1000 milliseconds.

Redis stores expiring rate-limit counters keyed by hashed email and IP.
Accounts, OTP challenges and sessions stay in PostgreSQL. In Redis mode, a
rate-limited request returns HTTP 429 with `Retry-After`. When Redis is
unavailable, affected requests return HTTP 503 with no automatic fallback.
The default backend remains PostgreSQL. Existing counters stay in their
original backend when you switch. For a shared deployment, use the same
Redis database and rate-limit secret across API instances.

## Kho media local bằng MinIO

Profile `storage` dùng đúng image MinIO đã được dùng trong
`MediaVerificationMinioIntegrationTests`. Đây là kho S3 local, không truy cập
Cloudflare R2. Các biến `R2_*` được dùng lại vì backend sử dụng S3 SDK.

Cấu hình trong `.env` (khóa riêng cho local, không dùng khóa staging):

```properties
R2_ENABLED=true
R2_ENDPOINT=https://minio.localhost:9000
R2_REGION=us-east-1
R2_BUCKET=masterenglish-media-local
R2_ACCESS_KEY_ID=<local-access-key>
R2_SECRET_ACCESS_KEY=<local-secret-key>
MINIO_TLS_DIR=<absolute-path>/.local/minio/tls
```

Profile storage này dùng HTTPS. Backend cũng chấp nhận HTTP trên loopback,
nhưng các bước bên dưới giữ TLS cho luồng browser/Docker. Trước khi bật
profile, chuẩn bị trong `MINIO_TLS_DIR`:

- `server/public.crt`, `server/private.key`: chứng chỉ có SAN `localhost`,
  `minio.localhost` và `127.0.0.1`.
- `server/CAs/local-ca.crt`: CA đã ký chứng chỉ; CA local chỉ cho phép miền
  `localhost` và địa chỉ loopback.
- `cacerts`: bản sao truststore của JRE backend, bổ sung CA local để giữ cả các
  CA công khai đang dùng cho SMTP và dịch vụ ngoài.

Trình duyệt Windows cần tin cậy CA local trong `Cert:\CurrentUser\Root`.
BE Docker cần mount riêng file `cacerts` ở chế độ chỉ đọc vào
`/app/local-tls/cacerts`, rồi đặt:

```properties
JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStore=/app/local-tls/cacerts -Djavax.net.ssl.trustStorePassword=changeit
```

Không tắt xác minh TLS. `.local/` và `.env` bị Git bỏ qua; không commit khóa.
DNS alias `minio.localhost` dùng trong Docker; trình duyệt Chromium truy cập
miền `.localhost` qua loopback. Chỉ bind cổng storage vào `127.0.0.1`.

Khởi động, dùng cùng project Compose với PostgreSQL hiện tại (thêm
`-p masterenglish-dev-latest` nếu dùng project đã thiết lập trong phiên local):

```powershell
docker compose --env-file .env -f compose.local.yaml --profile storage up -d --wait minio
```

Sau lần khởi động đầu, tạo bucket private. Thay tên container dưới đây nếu
project Compose có tên khác:

```powershell
docker exec masterenglish-dev-latest-minio-1 /bin/bash -ec 'mkdir -p /tmp/masterenglish-mc/certs/CAs; cp /certs/CAs/local-ca.crt /tmp/masterenglish-mc/certs/CAs/local-ca.crt; mc --config-dir /tmp/masterenglish-mc alias set local https://localhost:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD"; mc --config-dir /tmp/masterenglish-mc mb --ignore-existing local/masterenglish-media-local'
```

Console: `https://localhost:9001`, đăng nhập bằng `R2_ACCESS_KEY_ID` và
`R2_SECRET_ACCESS_KEY` trong `.env`. File nằm trong volume `minio_local_data`;
metadata media nằm trong PostgreSQL. Không dùng `down -v` nếu muốn giữ dữ liệu.
Upload qua API media của ứng dụng, chờ `READY` rồi mới import đề; upload trực
tiếp trong console không tự tạo metadata cho ứng dụng.

Giới hạn tạo yêu cầu upload là 100 yêu cầu/giờ/tài khoản quản trị theo mặc định.
Có thể cấu hình `app.media.upload.max-hourly-requests-per-actor` khi nhập media
theo đợt; giá trị không dương quay về 100. Giới hạn 3 yêu cầu đang mở, quota
storage và kiểm tra quyền vẫn giữ nguyên. Trên môi trường dùng chung, chỉ tăng
trong cửa sổ nhập dữ liệu đã thống nhất và đưa về mặc định sau khi hoàn tất.
Chi tiết tách code và dữ liệu test: [hướng dẫn bàn giao ETS](docs/toeic/STAGING_DATA.md).

## Run tests

```powershell
.\gradlew.bat test
```

The generated Spring Boot context test uses its own PostgreSQL 17 container.
It does not use the local database credentials or the local profile. Docker
Desktop must be running for this test.
