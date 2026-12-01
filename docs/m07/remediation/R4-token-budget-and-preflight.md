# R4 · Byte limit, token budget và preflight

Adapter trước đây so độ dài HTTP JSON với `maxInputTokens` và chỉ thực hiện khi request đã PROCESSING. `TutorBudget` đọc lại một số cấu hình theo ngưỡng riêng.

- `AiProperties` bind một lần. Giá model, admission và input/output cùng nguồn với adapter và ledger. Cấu hình không hợp lệ khiến AI unavailable. `AI_MAX_REQUEST_BYTES` bổ sung giới hạn HTTP JSON, bên cạnh input/output token và response bytes.
- `AiGeneration.Prepared` đóng gói request thực. `OpenAiCompatibleAiGeneration` giữ nguyên body kiểm tra lúc prepare. Ước lượng input là byte UTF-8 của message text và cấu hình schema cộng 128 framing. Reserve theo giới hạn cấu hình; đánh giá tokenizer, context window và giá cho production model còn chờ model được duyệt.
- `AiTutorServiceImpl` xử lý replay trước preflight. Mọi lỗi xác định của context hoặc budget trước reserve trả ProblemDetail và không tạo hàng quota. Quota được giữ nguyên theo UTC, policy lock, unique key và lease. Ledger tái kiểm tra cờ và quyền trước dispatch và thử giới hạn hiện hành nếu có usage vượt reserve.
- Provider reject rõ ràng ghi FAILED theo contract. Có usage hợp lệ nhưng output sai thì ghi đầy đủ usage. Timeout, lỗi mạng hoặc thiếu usage giữ UNCERTAIN. Không tự redispatch. Cảnh báo khi input hoặc output thực vượt reserve chỉ chứa số lượng token.
- Regression mock HTTP kiểm tra preflight, budget độc lập, payload sau prepare, usage, timeout và reject. Test tích hợp so sánh quota khi preflight fail, kiểm tra quyền/cờ sau reserve, accounting khi vượt trần, ownership, concurrent duplicate, lease và transaction.

Xem kết quả chạy thực tế tại [R5](R5-backend-verification.md).
