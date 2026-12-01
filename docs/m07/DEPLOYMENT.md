# Vận hành M07

## Local với provider mock

1. Dùng JDK 21 và PostgreSQL 17 theo LOCAL_SETUP.md. Trong `.env` của API đặt `AI_ENABLED=true`, `AI_PROVIDER=mock`, `AI_ALLOW_MOCK=true`. Khởi động API bằng `.\gradlew.bat bootRun --args="--spring.profiles.active=local"`. Mock chỉ khả dụng trong profile local/test.
2. Trong Web đặt BACKEND_URL về API cục bộ rồi chạy `npm ci` và `npm run dev`. Đăng nhập tài khoản SYSTEM_ADMIN, mở quản trị hệ thống và bật riêng cờ ai_tutor_chat. Xem cấu hình bằng GET /api/v1/admin/system/quotas/ai/config.
3. Dùng câu hỏi Grammar tự biên có source liên kết ngay khi soạn revision. SYSTEM_ADMIN xác minh căn cứ cấp phép và phạm vi provider, rồi gọi `PUT /api/v1/admin/content/sources/{id}/ai-permission` với body `{"allowed":true,"reason":"Căn cứ cấp phép đã được xác minh"}`. API yêu cầu cookie/CSRF tương ứng với phiên quản trị và trả 204. Dùng văn bản căn cứ phù hợp để lưu audit. Tất cả revision phụ thuộc và nguồn media liên quan cũng cần đủ quyền. Không cấp hàng loạt cho seed hay cho mọi nguồn ACTIVE.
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
| AI_MAX_INPUT_TOKENS, AI_MAX_OUTPUT_TOKENS | Mặc định 6000 và 1000. Phạm vi lần lượt 1–100000 và 1–10000. |
| AI_MAX_REQUEST_BYTES | Mặc định 32768 byte cho toàn bộ HTTP body, trong khoảng 1024–1048576. |
| AI_MAX_RESPONSE_BYTES, AI_MAX_PENDING_REQUESTS | Mặc định 65536 byte và 8 lượt được tiếp nhận đồng thời trên mỗi JVM. Phạm vi lần lượt 1024–1048576 byte và 1–128 lượt. |

Đặt ngân sách USD qua policy trước khi gọi thật. Adapter kiểm tra hai giới hạn độc lập trước khi reserve. Giới hạn HTTP dùng byte của JSON body thực gửi. Ước lượng input dùng byte UTF-8 của hai message và schema với 128 token dự phòng cho framing. Lượt vượt một trong hai giới hạn nhận AI_CONTEXT_UNAVAILABLE trước khi tạo hàng ledger. Cấu hình sai kiểu, giới hạn ngoài phạm vi hoặc giá chưa hợp lệ giữ AI ở trạng thái không khả dụng. Xác nhận kích thước bài đọc Part 6–7 và timeout đầu cuối trên staging trước khi chọn hạn mức. Giá trị mặc định cho phép 10 lượt/người/ngày, đồng thời 1/người và 3/toàn hệ thống. Daily cost mặc định bằng 0. Khi đổi model hoặc nhà cung cấp, cần rà soát lại phạm vi consent của nguồn. Chỉ chạy live smoke dưới phê duyệt và ngân sách cụ thể.

## Triển khai và khôi phục

V31 của bản M07 độc lập đã chạy trên PostgreSQL demo cục bộ `masterenglish_m07` và các container kiểm thử tạm. DB local chính được kiểm tra đang ở V30. GitHub Deployments không có bản triển khai nhánh `m7`. Giữ DB demo cũ với artifact M07 tương ứng. Dùng DB test mới để chạy nhánh hợp nhất, hoặc nâng cấp DB có lịch sử V30 hay V31/V32 của M06. Trước khi chạy trên một DB khác, đọc `flyway_schema_history` để xác minh script tại V31. Nếu DB cần giữ dữ liệu đã ghi `V31__ai_tutor.sql`, cần kế hoạch nâng cấp riêng trước khi chạy artifact hợp nhất.

Áp dụng V33 bằng Flyway sau V31/V32 của M06 cùng backend tương thích, giữ master/cờ tắt. Xác minh /ai/status, quyền admin, rate/quota, kiểm thử mock và đo Results/Practice trong môi trường thử nghiệm. Sau nghiệm thu provider và dữ liệu được phép, bật một đợt có giới hạn bằng policy. Theo dõi ai_requests (status, error_code, latency_ms, prompt_version, provider, model), view ai_daily_usage, lỗi provider, CPU, heap, thread và Hikari. Dòng toàn hệ thống trong view có user_id NULL. Với UNCERTAIN, token và chi phí là mức dự phòng bảo thủ.

Tắt ai_tutor_chat để ngừng dispatch mới. Lượt đã chuyển PROCESSING có thể kết thúc. Giữ ledger và khóa idempotency để đối chiếu hóa đơn. Tắt master config và khởi động lại nếu cần gỡ cấu hình provider. Thu hồi quyền qua cùng endpoint quản trị với `allowed:false` và lý do. Kiểm tra lần dispatch mới, replay và feedback của nguồn bị thu hồi. Theo dõi cảnh báo `AI provider usage exceeded reservation` khi usage thực tế vượt mức dự phòng. Không cần migration ngược để tắt M07.
