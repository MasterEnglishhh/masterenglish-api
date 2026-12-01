# Vận hành M07

## Local với provider mock

1. Dùng JDK 21 và PostgreSQL 17 theo LOCAL_SETUP.md. Trong `.env` của API đặt `AI_ENABLED=true`, `AI_PROVIDER=mock`, `AI_ALLOW_MOCK=true`. Khởi động API bằng `.\gradlew.bat bootRun --args="--spring.profiles.active=local"`. Mock chỉ khả dụng trong profile local/test.
2. Trong Web đặt BACKEND_URL về API cục bộ rồi chạy `npm ci` và `npm run dev`. Đăng nhập tài khoản SYSTEM_ADMIN, mở quản trị hệ thống và bật riêng cờ ai_tutor_chat. Xem cấu hình bằng GET /api/v1/admin/system/quotas/ai/config.
3. Dùng câu hỏi Grammar tự biên có source liên kết ngay khi soạn revision. Người quản trị dữ liệu xác minh quyền đưa nội dung lên provider, rồi cấp `content_sources.ai_processing_allowed` cho đúng source trong PostgreSQL. Ví dụ trong psql, sau khi đặt biến source_id thành UUID đã duyệt, chạy `UPDATE content_sources SET ai_processing_allowed=true WHERE id=:'source_id'::uuid AND status='ACTIVE' RETURNING id;`. Ghi căn cứ cấp phép và phạm vi provider trong hồ sơ quản trị nguồn. Tất cả revision phụ thuộc và nguồn media liên quan cũng cần đủ quyền. Không cấp hàng loạt cho seed hay cho mọi nguồn ACTIVE.
4. Đăng nhập Learner, nộp bài Grammar, vào trang kết quả, chọn một câu và nhấn Hỏi AI Tutor. Nút Hữu ích/Chưa hữu ích gửi feedback. Có thể dùng test dưới đây để tự tạo fixture đã cấp phép trên DB tạm.

### Chạy smoke test xuyên hai repo

Đặt hai checkout cạnh nhau với tên masterenglish-api và masterenglish-web. Web dùng Node 24, trình duyệt Playwright (Edge trên Windows), OpenSSL và `npm run build:pages`. Trong PowerShell tại API chạy:

```powershell
$env:M07_BROWSER_SMOKE='1'
.\gradlew.bat test --tests '*AiTutorIntegrationTests.actualBrowserThroughPagesProxy' --rerun-tasks
Remove-Item Env:M07_BROWSER_SMOKE
```

Test dùng PostgreSQL qua Testcontainers, API thật trên cổng loopback động, Pages Function qua adapter Node ở cổng loopback 13807 và tài khoản dùng một lần. Credential đi qua stdin. Dữ liệu học liệu, lượt nộp và feedback chỉ thuộc DB test.

## Provider thật tại môi trường thử nghiệm

Chọn nhà cung cấp có API Chat Completions tương thích JSON Schema strict và trả token usage. Xác minh điều khoản xử lý học liệu, model, giới hạn context và giá trước khi cấp quyền. Adapter gửi một request và không tự sửa JSON bằng một cuộc gọi thứ hai. [Hợp đồng Structured Outputs](https://developers.openai.com/api/docs/guides/structured-outputs).

| Env | Giá trị cần cung cấp |
| --- | --- |
| AI_PROVIDER, AI_ENABLED | openai-compatible, true |
| AI_MODEL, AI_BASE_URL | Model đã duyệt, URL HTTPS gốc kết thúc ở API version (adapter nối chat/completions). |
| AI_API_KEY | Secret của môi trường backend. |
| AI_INPUT_PRICE_MICROS_PER_MILLION, AI_OUTPUT_PRICE_MICROS_PER_MILLION | Đơn giá nguyên micro-USD trên một triệu token tương ứng. |
| AI_PRICE_VERSION | Mã bảng giá áp dụng cho đúng provider/model. |
| AI_CONNECT_TIMEOUT, AI_REQUEST_TIMEOUT | Mặc định 3s và 15s. |
| AI_MAX_INPUT_TOKENS, AI_MAX_OUTPUT_TOKENS | Mặc định 6000 và 1000. |
| AI_MAX_RESPONSE_BYTES, AI_MAX_PENDING_REQUESTS | Mặc định 65536 byte và 8 lượt được tiếp nhận đồng thời trên mỗi JVM. |

Đặt ngân sách USD qua policy trước khi gọi thật. MVP dùng kích thước UTF-8 của prompt và payload làm giới hạn bảo thủ cho input. Ngữ cảnh dài có thể trả AI_CONTEXT_UNAVAILABLE trước khi gửi. Xác nhận kích thước bài đọc Part 6–7 và timeout đầu cuối trên staging trước khi chọn hạn mức. Giá trị mặc định cho phép 10 lượt/người/ngày, đồng thời 1/người và 3/toàn hệ thống. Daily cost mặc định bằng 0. Khi đổi model hoặc nhà cung cấp, cần rà soát lại phạm vi consent của nguồn. Chỉ chạy live smoke dưới phê duyệt và ngân sách cụ thể.

## Triển khai và khôi phục

V31 của bản M07 độc lập đã chạy trên PostgreSQL demo cục bộ `masterenglish_m07` và các container kiểm thử tạm. DB local chính được kiểm tra đang ở V30. GitHub Deployments không có bản triển khai nhánh `m7`. Giữ DB demo cũ với artifact M07 tương ứng. Dùng DB test mới để chạy nhánh hợp nhất, hoặc nâng cấp DB có lịch sử V30 hay V31/V32 của M06. Trước khi chạy trên một DB khác, đọc `flyway_schema_history` để xác minh script tại V31. Nếu DB cần giữ dữ liệu đã ghi `V31__ai_tutor.sql`, cần kế hoạch nâng cấp riêng trước khi chạy artifact hợp nhất.

Áp dụng V33 bằng Flyway sau V31/V32 của M06 cùng backend tương thích, giữ master/cờ tắt. Xác minh /ai/status, quyền admin, rate/quota, kiểm thử mock và đo Results/Practice trong môi trường thử nghiệm. Sau nghiệm thu provider và dữ liệu được phép, bật một đợt có giới hạn bằng policy. Theo dõi ai_requests (status, error_code, latency_ms, prompt_version, provider, model), view ai_daily_usage, lỗi provider, CPU, heap, thread và Hikari. Dòng toàn hệ thống trong view có user_id NULL. Với UNCERTAIN, token và chi phí là mức dự phòng bảo thủ.

Tắt ai_tutor_chat để ngừng dispatch mới. Lượt đã chuyển PROCESSING có thể kết thúc. Giữ ledger và khóa idempotency để đối chiếu hóa đơn. Tắt master config và khởi động lại nếu cần gỡ cấu hình provider. Thu hồi quyền bằng cách đặt ai_processing_allowed=false cho đúng nguồn, sau đó kiểm tra replay/feedback bị chặn. Không cần migration ngược để tắt M07.
