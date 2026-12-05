# Báo cáo triển khai xử lý HTTP 429 cho M7 AI Tutor trên nhánh `staging` (Backend)

- **Repository:** `MasterEnglishhh/masterenglish-api`
- **Branch hiện tại:** `staging` (tracking `origin/staging`)
- **Commit `HEAD` trước chỉnh sửa:** `7aa238447d074514355b3f55ae93afda2adee206` (`Merge pull request #31 from MasterEnglishhh/dev`)
- **Commit `HEAD` sau chỉnh sửa:** `7aa238447d074514355b3f55ae93afda2adee206` (chưa tạo commit mới)
- **Trạng thái Git:** Đã sửa và kiểm thử cục bộ; **chưa commit, chưa push, chưa tạo PR, chưa merge, chưa deploy**.

---

## 1. Phạm vi và nguyên tắc tuân thủ

- Chỉ làm việc trên nhánh `staging` của `masterenglish-api`.
- Không bật `AI_ENABLED`, không thay đổi `ai_tutor_chat` feature flag, không cấu hình Gemini API Key, không gửi request tới Google Gemini.
- Không sửa Flyway migration, không thay đổi schema database, không sửa `ErrorCode.java`, không sửa cấu trúc `TutorResultResponse`, không thay đổi quota/budget/model/timeout/concurrency.
- Không sửa hoặc ghi đè hai file báo cáo untracked có sẵn trên workspace trước khi bắt đầu (`docs/reports/M7_GEMINI_INTEGRATION_ASSESSMENT.md`, `docs/reports/M7_GEMINI_PHASE1_COMPATIBILITY_REPORT.md`).

---

## 2. Danh sách file đã sửa và thêm mới

| Trạng thái | Đường dẫn | Mục đích |
|---|---|---|
| Sửa | `src/main/java/com/masterenglish/api/infrastructure/ai/OpenAiCompatibleAiGeneration.java` | Tách nhánh `status == 429` để ném `Failure("AI_PROVIDER_RATE_LIMITED", false, "AI provider rate limit exceeded.")`, thay vì gộp chung vào `AI_PROVIDER_REJECTED`. |
| Sửa | `docs/m07/CONTRACT.md` | Bổ sung quy ước hợp đồng M7 cho `AI_PROVIDER_RATE_LIMITED`: `uncertain=false`, giải phóng giữ chỗ token/chi phí nhưng vẫn tính 1 lượt ngày, ledger lưu `FAILED`, API trả HTTP 200 với `TutorResultResponse`, không tự động retry. |
| Sửa | `src/test/java/com/masterenglish/api/infrastructure/ai/OpenAiCompatibleAiGenerationTests.java` | Cập nhật test `rateLimitIsRejectedWithoutAnUncertainCharge()` kiểm tra `AI_PROVIDER_RATE_LIMITED`, `uncertain=false`, `measuredUsage=null`, không retry (`requests == 1`), không lộ `RESOURCE_EXHAUSTED` / `Retry-After`; bổ sung `nonRateLimitClientErrorRemainsProviderRejectedWithoutRetry()` kiểm tra HTTP 400 vẫn trả `AI_PROVIDER_REJECTED`. |
| Sửa | `src/test/java/com/masterenglish/api/modules/aitutor/AiTutorIntegrationTests.java` | Bổ sung integration test `providerRateLimitSavesFailedLifecycleReleasesReservationAndReplaysIdempotently()` cho full lifecycle HTTP 200, bảng `ai_requests`, view `ai_daily_usage` và replay idempotent. |
| Thêm mới | `src/test/java/com/masterenglish/api/modules/aitutor/service/impl/AiTutorRateLimitLifecycleTests.java` | Unit test JVM thuần (không cần Docker) ghép `OpenAiCompatibleAiGeneration` (nói chuyện với `HttpServer` local trả HTTP 429 + `Retry-After: 30`) cùng `AiRequestLedger`, `TutorBudget`, `AiPromptBuilder`, `AiOutputValidator` và `AiTutorServiceImpl` với repository mock để kiểm chứng toàn bộ vòng đời xử lý và replay idempotent. |

Thống kê `git diff --stat` đối với các file đang theo dõi: `4 files changed, 94 insertions(+), 6 deletions(-)`.

---

## 3. Hành vi trước và sau thay đổi

### Trước thay đổi
- Trong `OpenAiCompatibleAiGeneration.send()`, mọi phản hồi HTTP `status < 200 || status >= 300` được phân loại nhị phân:
  - `>= 500` → `AI_PROVIDER_UNAVAILABLE` (`uncertain = true`).
  - Còn lại (bao gồm HTTP `429`) → `AI_PROVIDER_REJECTED` (`uncertain = false`).
- Không có mã lỗi riêng để phân biệt giới hạn tốc độ từ nhà cung cấp LLM với lỗi từ chối yêu cầu thông thường (400/401/403).

### Sau thay đổi
- Luồng xử lý khi Google Gemini hoặc nhà cung cấp OpenAI-compatible trả HTTP `429`:
  1. `OpenAiCompatibleAiGeneration` nhận `status == 429`, không đọc/phản chiếu nội dung lỗi chi tiết của provider hay `Retry-After` vào exception message, không tự động retry (`client.send` chỉ thực thi đúng 1 lần), ném `Failure("AI_PROVIDER_RATE_LIMITED", false, "AI provider rate limit exceeded.")`.
  2. Các lỗi client không phải 429 (như 400) vẫn vào `AI_PROVIDER_REJECTED` (`uncertain = false`); các lỗi 5xx vẫn vào `AI_PROVIDER_UNAVAILABLE` (`uncertain = true`).
  3. `AiTutorServiceImpl.execute()` bắt `AiGeneration.Failure` và gọi `ledger.finish(id, failure.measuredUsage(), failure.code(), failure.uncertain())`.
  4. `AiRequestLedger` / `TutorCall.fail(...)`: do `uncertain = false` và `measuredUsage = null`, `TutorCall` lưu `status = "FAILED"`, `errorCode = "AI_PROVIDER_RATE_LIMITED"`, `inputTokens = 0`, `outputTokens = 0`, `estimatedCostMicros = 0` và giải phóng toàn bộ giữ chỗ token/chi phí (`reserved_tokens = 0`, `reserved_cost = 0`). View `ai_daily_usage` vẫn tính 1 lượt ngày cho bản ghi đã reserve.
  5. `AiTutorController` tiếp tục trả HTTP `200` với `TutorResultResponse(id, "FAILED", null, "AI_PROVIDER_RATE_LIMITED", [], [])`. Không thay đổi `ErrorCode.java` dùng cho `ProblemDetail`.
  6. Khi client gửi lại cùng `Idempotency-Key`, `AiTutorServiceImpl` trả lại bản ghi `FAILED` đã lưu trong ledger mà không gọi lại nhà cung cấp.

---

## 4. Kiểm thử và xác minh thực tế

Mọi lệnh dưới đây được chạy sau khi `spotlessApply` định dạng lần cuối:

### 4.1. Kiểm tra định dạng & bộ test mục tiêu (không cần Docker)
Lệnh thực thi:
```powershell
.\masterenglish-api\gradlew.bat -p masterenglish-api spotlessCheck test `
  --tests com.masterenglish.api.infrastructure.ai.OpenAiCompatibleAiGenerationTests `
  --tests com.masterenglish.api.modules.aitutor.service.impl.AiTutorRateLimitLifecycleTests `
  --tests com.masterenglish.api.config.AiPropertiesTests `
  --tests com.masterenglish.api.modules.aitutor.service.impl.AiPromptAndOutputTests `
  --tests com.masterenglish.api.common.error.BusinessErrorContractTests `
  --tests com.masterenglish.api.ArchitectureTests `
  --tests com.masterenglish.api.LayerArchitectureTests --no-daemon
```
- **Kết quả:** `BUILD SUCCESSFUL in 1m 16s` (exit code `0`).
- **Số liệu từ XML (`build/test-results/test/`):** 7 suite, tổng **63 test, 0 failures, 0 errors, 0 skipped**:
  - `OpenAiCompatibleAiGenerationTests`: `tests=10, failures=0, errors=0, skipped=0`
  - `AiTutorRateLimitLifecycleTests`: `tests=1, failures=0, errors=0, skipped=0`
  - `AiPromptAndOutputTests`: `tests=17, failures=0, errors=0, skipped=0`
  - `AiPropertiesTests`: `tests=4, failures=0, errors=0, skipped=0`
  - `BusinessErrorContractTests`: `tests=13, failures=0, errors=0, skipped=0`
  - `ArchitectureTests`: `tests=1, failures=0, errors=0, skipped=0`
  - `LayerArchitectureTests`: `tests=17, failures=0, errors=0, skipped=0`

### 4.2. Bộ kiểm tra đầy đủ `./gradlew spotlessCheck check`
Lệnh thực thi:
```powershell
.\masterenglish-api\gradlew.bat -p masterenglish-api spotlessCheck check --no-daemon
```
- **Các task đạt:** `:spotlessJava`, `:spotlessJavaCheck`, `:spotlessCheck`, `:compileJava`, `:bootJar`, `:compileTestJava`.
- **Task `:test`:** Exit code `1` do môi trường cục bộ **không chạy Docker daemon** (`docker info` lỗi không tìm thấy named pipe `//./pipe/docker_engine`).
- **Thống kê thực tế từ toàn bộ 201 file XML kết quả:**
  - Tổng: `1242 tests completed`, `574 failed`, `0 errors`, `193 skipped`.
  - **96 suite PASS** (bao gồm `AiTutorEvaluationHarnessTests`, các unit test adapter, service, security, error contract, và ArchUnit tests).
  - **105 suite FAIL** (574 tests): rà soát stack trace từ toàn bộ XML xác nhận **100% các thất bại (574/574)** đều xuất phát từ lỗi khởi tạo Testcontainers/Docker (`DockerClientProviderStrategy` / `DockerClientDelegate.authConfig`) hoặc lỗi `IllegalStateException` do Spring `DefaultCacheAwareContextLoaderDelegate` bỏ qua lần khởi tạo `ApplicationContext` kế tiếp dùng `TestcontainersConfiguration`. Không có lỗi biên dịch, lỗi Spotless hay assertion failure nào ngoài nguyên nhân thiếu Docker.
  - Vì lý do trên, `AiTutorIntegrationTests` (18 tests, bao gồm test mới `providerRateLimitSavesFailedLifecycleReleasesReservationAndReplaysIdempotently()`) **chưa thực thi được thân kiểm thử với PostgreSQL Testcontainers** trên máy cục bộ.

### 4.3. Vệ sinh diff và bảo mật
- `git -C masterenglish-api diff --check`: exit code `0` (không có lỗi khoảng trắng/cuối dòng).
- Không chứa API Key, token, chuỗi cấu hình `.env`, hay body/header phản hồi thô từ Google trong code hoặc thông báo lỗi.
- `src/main/resources/db/migration/` và các file cấu hình runtime/environment không thay đổi.

---

## 5. Vấn đề tồn đọng và khuyến nghị

1. **Cần chạy lại integration tests với Docker:** Cần bật Docker daemon (hoặc chạy pipeline GitHub Actions CI trên runner Linux có Docker) để xác minh toàn bộ `AiTutorIntegrationTests` và `./gradlew spotlessCheck check` với PostgreSQL Testcontainers thật.
2. **Header `Retry-After`:** Theo phạm vi đã phê duyệt, backend chưa parse `Retry-After` sang trường riêng của DTO để tránh đổi `TutorResultResponse` contract và chưa thêm logic tự retry.

---

## 6. Trạng thái Git hiện tại

- Nhánh: `staging` (`origin/staging`)
- Chưa commit, chưa push, chưa tạo PR, chưa merge, chưa deploy. Đang dừng để chờ chủ dự án rà soát diff.
