# M07 v1 — hợp đồng tích hợp
Bản chốt cho API 599ea088 và Web 63ec0430. API dùng cookie/CSRF và xác thực phiên như Practice. Các route learner yêu cầu LEARNER. Dữ liệu trả về có Cache-Control no-store.

| Method | Đường dẫn sau /api/v1 | Ngữ nghĩa |
| --- | --- | --- |
| GET | /ai/status | enabled, remainingRequests, dailyRequestLimit cho người đang đăng nhập. |
| POST | /ai/explain-question | Idempotency-Key UUID. Body đúng bốn trường attemptId, snapshotId, intent, language. language chỉ vi. |
| GET | /ai/requests/{id} | Đọc lại cùng kết quả, kiểm tra quyền hiện tại. |
| POST | /ai/feedback | {requestId,helpful}. Upsert trên phản hồi thành công của chính người học. 204. |
| GET, PUT | /admin/system/quotas/ai/policy | SYSTEM_ADMIN. Các số nguyên userDailyRequests, globalDailyRequests, userDailyTokens, globalDailyTokens, userDailyCostMicros, globalDailyCostMicros, userConcurrency, globalConcurrency. |
| GET | /admin/system/quotas/ai | Số token theo usage ledger UTC qua DTO quản trị hiện có. |
| PUT | /admin/system/feature-flags/ai_tutor_chat | Body {enabled}. Audit kèm actor. |
| PUT | /admin/content/sources/{id}/ai-permission | SYSTEM_ADMIN. Body {allowed,reason}, reason từ 1–500 ký tự. Trả 204. Nguồn phải ACTIVE và đủ điều kiện công bố khi cấp. Grant và revoke được audit. |

Intent gồm EXPLAIN_MISTAKE, EXPLAIN_CORRECT, EXPLAIN_OPTIONS, EXPLAIN_CONCEPT. Cùng người dùng và khóa với payload khác trả 409 IDEMPOTENCY_CONFLICT. Khóa cũ với payload khớp đọc lại request. Envelope gồm id, status, answer, errorCode, relatedLessons, relatedDecks. Hai danh sách dùng {id,title}, xác minh lại ở thời điểm đọc. Chỉ SUCCEEDED có answer. RESERVED và PROCESSING trả 202. Trạng thái cuối trả 200, bao gồm FAILED và UNCERTAIN với errorCode để client có thể replay mà không phát sinh cuộc gọi.

Lỗi trước khi nhận xử lý dùng ProblemDetail. 400 VALIDATION_ERROR, 401 UNAUTHENTICATED, 403 ACCESS_DENIED hoặc AI_CONTENT_NOT_ALLOWED, 404 RESOURCE_NOT_FOUND nếu sai owner hoặc snapshot, 409 ATTEMPT_NOT_SUBMITTED hoặc AI_CONTEXT_UNAVAILABLE, 429 AI_QUOTA_EXCEEDED, 503 AI_DISABLED hoặc AI_PROVIDER_UNAVAILABLE. Timeout sau dispatch ghi AI_PROVIDER_TIMEOUT và giữ chi phí bảo thủ. Output sai ghi AI_INVALID_OUTPUT. Việc chấm điểm và lời giải chuẩn thuộc Results.

Khi nhà cung cấp LLM bên ngoài trả HTTP 429 sau dispatch, adapter phân loại thành `AI_PROVIDER_RATE_LIMITED` với `uncertain=false` (không thuộc `ErrorCode` dùng cho `ProblemDetail`), giải phóng phần token và chi phí giữ chỗ nhưng vẫn tính một lượt ngày cho bản ghi đã reserve; ledger lưu trạng thái `FAILED`, endpoint `/ai/explain-question` và `/ai/requests/{id}` vẫn trả HTTP 200 với `TutorResultResponse` chứa `errorCode="AI_PROVIDER_RATE_LIMITED"`. Cả backend và client không tự động retry khi gặp lỗi này.

Cờ vận hành kiểm tra khi nhận và ngay trước khi chuyển PROCESSING. Yêu cầu đã được phép dispatch ở thời điểm tắt có thể hoàn tất. Quyền xem lại và quyền dùng học liệu kiểm tra lại khi trả kết quả và feedback. Việc tắt sinh lời giải mới vẫn cho đọc lại kết quả còn quyền.

Chi phí tính theo micro-USD. Reservation giữ trần input/output theo giá versioned tại lúc nhận. Sau lỗi không rõ mức sử dụng, ledger ghi mức dự phòng thành ước tính bảo thủ. Ngày ghi sổ cố định lúc reserve theo UTC. Mỗi hàng đã reserve dùng một lượt trong ngày, kể cả khi chuyển FAILED. Replay cùng khóa dùng lại hàng đó. FAILED trước dispatch giải phóng phần token và chi phí giữ chỗ.

Quản trị đọc GET /api/v1/admin/system/quotas/ai/config với bốn boolean masterEnabled, providerAvailable, budgetConfigured, flagEnabled. Các trường chỉ mô tả cấu hình và cờ hiện hành.

Với khóa mới, projection, sanitization và kiểm tra budget diễn ra trước quota reservation. Ngữ cảnh chứa dữ liệu nhạy cảm không thể xử lý, vượt input budget hoặc vượt byte limit trả 409 `AI_CONTEXT_UNAVAILABLE`, không tạo request hay trừ quota ngày. Replay có kết quả tiếp tục dùng payload hash, ownership, submitted state và quyền hiện tại rồi đọc kết quả đã lưu.
