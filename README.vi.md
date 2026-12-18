<div align="center">

# MasterEnglish API

**Backend Spring Boot 4 theo kiến trúc Modular Monolith cho MasterEnglish — từ vựng, ngữ pháp, luyện thi TOEIC, AI Tutor và chấm phát âm.**

[![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/projects/jdk/21/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Spring Modulith](https://img.shields.io/badge/Spring%20Modulith-2.1.1-6DB33F?logo=spring&logoColor=white)](https://spring.io/projects/spring-modulith)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Redis](https://img.shields.io/badge/Redis-Rate%20Limit-DC382D?logo=redis&logoColor=white)](https://redis.io/)
[![Cloudflare R2](https://img.shields.io/badge/Cloudflare%20R2-Storage-F38020?logo=cloudflare&logoColor=white)](https://developers.cloudflare.com/r2/)

[English](README.md) | **Tiếng Việt**

**[✨ Tính năng](#features) • [🚀 Quick Start](#quick-start) • [📦 Sử dụng & CI/CD](#usage) • [❓ FAQ](#faq) • [🛠️ Công nghệ](#tech-stack)**

</div>

---

<a id="features"></a>
## ✨ Tính năng

| Module | Chức năng chính |
| --- | --- |
| **Định danh & Bảo mật** | Xác thực JWT qua cookie HttpOnly, bảo vệ CSRF, đăng ký & quên mật khẩu qua OTP 6 số, rate limit bằng Redis |
| **Từ vựng & Chấm phát âm** | Bộ từ, flashcard, học viên thu âm gửi bài (`POST/GET /api/v1/vocabulary/voice-submissions`) và giáo viên `CONTENT_ADMIN` chấm thủ công |
| **Ngữ pháp & Luyện TOEIC** | Bộ đề luyện tập, import đề từ XLSX (`fastexcel-reader`), đồng bộ đồng hồ `serverNow`, lưu đáp án idempotent, xem giải thích sau nộp |
| **Kết quả, Dashboard & Học tập** | Lịch sử làm bài, sổ lỗi và luyện lại lỗi (M06), thống kê tiến độ và mục tiêu học tập |
| **AI Tutor & Thông báo** | Trợ lý AI Tutor, thông báo qua email/ứng dụng kèm quản lý hạn mức gửi |
| **Quản trị & Nội dung** | Quản trị nội dung, kiểm duyệt media, quản lý người dùng/quyền và API thống kê tổng quan |

---

<a id="quick-start"></a>
## 🚀 Quick Start

> [!IMPORTANT]
> Chạy mọi lệnh từ thư mục `masterenglish-api` với **Java 21**. Tuyệt đối không đưa `.env`, credential hoặc dữ liệu test local lên Git.

1. **Cấu hình biến môi trường**

   ```powershell
   Copy-Item .env.example .env
   ```

   Điền đầy đủ cấu hình database local, `JWT_SECRET`, `OTP_HMAC_SECRET`, `RATE_LIMIT_SECRET`, storage và SMTP.

2. **Khởi động hạ tầng local** (PostgreSQL 17, Redis, Mailpit, MinIO)

   ```powershell
   docker compose -f compose.local.yaml up -d
   ```

3. **Chạy API với profile `local`**

   ```powershell
   .\gradlew.bat bootRun --args='--spring.profiles.active=local'
   ```

4. **Kiểm tra dịch vụ**

   - Health check: `http://127.0.0.1:8080/api/actuator/health`
   - CSRF bootstrap: `http://127.0.0.1:8080/api/v1/auth/csrf`
   - Hộp thư Mailpit local (xem mã OTP): `http://127.0.0.1:8025`

> [!TIP]
> Nếu đã có database local trước đó, hãy giữ đúng username/password hiện tại trong `.env` — đổi giá trị ở `.env.example` không tự cập nhật mật khẩu trong volume `postgres_local_data` đã tồn tại.

---

<a id="usage"></a>
## 📦 Sử dụng, Kiểm thử & Triển khai

### Gradle & Format mã nguồn

```powershell
# Kiểm tra format Spotless, chạy toàn bộ test (Testcontainers) và đóng gói app.jar
.\gradlew.bat check bootJar

# Tự động format mã Java theo Spotless
.\gradlew.bat spotlessApply

# Chỉ kiểm tra format, không sửa file
.\gradlew.bat spotlessCheck
```

### Kiến trúc & Endpoint chính

- **Ranh giới Spring Modulith**: `admin`, `aitutor`, `content`, `dashboard`, `grammar`, `identity`, `learning`, `notifications`, `practice`, `results`, `vocabulary`.
- **Xác thực & Proxy Frontend**: Frontend gọi qua `BACKEND_URL=http://127.0.0.1:8080`. CSRF token tách biệt với JWT access token.
- **Thu âm chấm phát âm**:
  - Học viên: `POST/GET /api/v1/vocabulary/voice-submissions`, `GET /api/v1/vocabulary/voice-submissions/{id}/audio`
  - Giáo viên (`CONTENT_ADMIN`): `GET /api/v1/admin/voice-reviews`, `PUT /api/v1/admin/voice-reviews/{id}`, `GET /api/v1/admin/voice-reviews/{id}/audio`

### Docker & Xuất bản lên GHCR

```powershell
.\gradlew.bat spotlessCheck check bootJar
docker build --tag masterenglish-api:local .
```

- **Docker image**: Dùng Java 21 JRE, chạy với user `app` (UID `10001`). `.dockerignore` loại bỏ `.env`, lịch sử Git, mã nguồn và tài liệu khỏi build context.
- **CI/CD (`Backend CI`)**: Khi push `main`, workflow chạy Spotless, toàn bộ test, tạo `bootJar`, build image và xuất bản `ghcr.io/masterenglishhh/masterenglish-api:sha-<commit>` (triển khai theo digest ở repo Infra). Không bật profile `local` trên production.

### Cloudflare R2 Storage

Bật `R2_ENABLED=true` để dùng S3 client/presigner cho bucket R2 private (mặc định tắt ở local/CI):

| Biến | Nội dung |
| --- | --- |
| `R2_ENDPOINT` | HTTPS S3 endpoint từ Cloudflare (không kèm tên bucket trong path) |
| `R2_REGION` | `auto` |
| `R2_BUCKET` | Tên bucket private (ví dụ `masterenglish-media-production`) |
| `R2_ACCESS_KEY_ID` | Access Key ID của token giới hạn đúng bucket |
| `R2_SECRET_ACCESS_KEY` | Secret Access Key (chỉ truyền qua biến môi trường) |

Kiểm tra kết nối R2 thật từ `/srv/masterenglish` trên EC2:

```bash
docker compose --env-file .env.prod -f compose.production.yaml -f compose.https.yaml \
  run --rm --no-deps --entrypoint java api \
  -Dloader.main=com.masterenglish.api.infrastructure.runner.R2SmokeCheck \
  -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher
```

---

<a id="faq"></a>
## ❓ FAQ

<details>
<summary><b>1. Có cần repo Infra để chạy backend local không?</b></summary>
<br/>

Không. `compose.local.yaml` và `.env.example` nằm ngay trong `masterenglish-api`, dùng lại project `masterenglish-local` và volume `postgres_local_data`.
</details>

<details>
<summary><b>2. Tại sao chạy test tích hợp cần bật Docker?</b></summary>
<br/>

Test tích hợp dùng PostgreSQL tạm của Testcontainers để không ảnh hưởng đến database local của lập trình viên.
</details>

<details>
<summary><b>3. Điều gì xảy ra nếu bật R2 nhưng thiếu cấu hình hoặc sai HTTPS?</b></summary>
<br/>

Ứng dụng fail-closed và từ chối khởi động nếu `R2_ENABLED=true` nhưng thiếu biến bắt buộc hoặc `R2_ENDPOINT` không phải HTTPS origin.
</details>

<details>
<summary><b>4. Các khóa JWT, OTP và rate limit được quản lý thế nào?</b></summary>
<br/>

Không có khóa mặc định khi chạy ứng dụng. Bạn phải cấp `JWT_SECRET`, `OTP_HMAC_SECRET` và `RATE_LIMIT_SECRET` qua biến môi trường (`.env` ở local).
</details>

---

<a id="tech-stack"></a>
## 🛠️ Công nghệ sử dụng

| Công nghệ | Vai trò |
| --- | --- |
| **Java 21 & Spring Boot 4.1.2** | Runtime chính, WebMVC, Security, OAuth2 Resource Server |
| **Spring Modulith 2.1.1** | Phân tách ranh giới module, sự kiện nội bộ và architecture tests |
| **PostgreSQL 17 & Flyway** | Cơ sở dữ liệu chính và quản lý migration bất biến |
| **Redis (Lettuce)** | Rate limiting phân tán và bộ nhớ đệm |
| **Cloudflare R2 / MinIO (AWS SDK S3)** | Lưu trữ media và file thu âm phát âm riêng tư |
| **Spotless & Testcontainers** | Chuẩn hóa format mã nguồn và kiểm thử tích hợp với DB thật |

---

<a id="security"></a>
## ⚠️ Bảo mật & Lưu ý vận hành

> [!WARNING]
> Không bật `--spring.profiles.active=local` trên staging/production, không mở public access cho bucket R2 và không commit `.env` hay tài khoản test.

- `R2SmokeCheck` tạo và xóa file thử `_checks/<UUID>.txt` mà không khởi động Spring/Flyway; nếu cleanup lỗi, hãy kiểm tra xóa object còn sót dưới `_checks/`.

---

<a id="docs"></a>
## 📚 Tài liệu liên quan

- **Cài đặt & Bảo mật**: [LOCAL_SETUP.md](LOCAL_SETUP.md) • [LOCAL_SECURITY_SETUP.md](docs/LOCAL_SECURITY_SETUP.md) • [REGISTRATION_SETUP.md](docs/REGISTRATION_SETUP.md) • [PASSWORD_RESET_SETUP.md](docs/PASSWORD_RESET_SETUP.md)
- **Kiến trúc & Quy ước**: [ARCHITECTURE.md](docs/ARCHITECTURE.md) • [FORMATTING.md](docs/FORMATTING.md)
- **Cơ sở dữ liệu**: [APPROVED_BASELINE.md](docs/database/APPROVED_BASELINE.md) • [Database Checks](docs/database/checks/README.md)
- **Đặc tả M06**: [Spec](docs/m06/00-spec.md) • [Hợp đồng API](docs/m06/01-api-contract.md) • [Bằng chứng nghiệm thu](docs/m06/02-acceptance-evidence.md)
