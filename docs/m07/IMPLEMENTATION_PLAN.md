# Kế hoạch M07

| Task | Phụ thuộc | Điều kiện nghiệm thu |
| --- | --- | --- |
| [T0 — Research và contract](tasks/T0.md) | Brief và SRS/SDD v5.0 | Đối chiếu API với DTO và consumer |
| [T1 — Trusted context](tasks/T1.md) | T0 | Sai owner hoặc chưa nộp không nhận được dữ liệu |
| [T2 — Provider Java](tasks/T2.md) | T0 | Cấu hình thiếu chỉ vô hiệu hóa M07 |
| [T3 — Ledger và quota](tasks/T3.md) | T0, T2 | Replay và hai cấp quota đúng dưới tải đồng thời |
| [T4 — Prompt và điều phối](tasks/T4.md) | T1–T3 | Chỉ trả output hợp lệ; mất kết nối replay trạng thái cũ |
| [T5 — Recommendation và feedback](tasks/T5.md) | T1, T3–T4 | Sai owner bị chặn, tài liệu mất quyền bị loại |
| [T6 — Web và quản trị](tasks/T6.md) | T0, T4–T5 | Retry dùng khóa cũ; hai build target hợp lệ |
| [T7 — Xác minh và rollout](tasks/T7.md) | T1–T6 | Build hai repo, số liệu đo đính kèm; ghi gate còn mở |

Trạng thái thực chạy và giới hạn nghiệm thu xem VERIFICATION.md.
