# R2 · Hoàn thiện trusted context

`SnapshotBuilder` đã seal question refs. `TutorContextService` chỉ dùng evidence từ answer key trước remediation. Với câu đọc nhiều tài liệu, provider thiếu chỉ dẫn về tài liệu mà chính câu hỏi tham chiếu.

- `TutorContextService` tạo `questionRefs` từ `refs` của immutable question snapshot. Reference thiếu material key được bỏ qua, anchor có thể là null. Khai báo context v2 cùng tài nguyên `system-v2.txt`; `AiOutputValidator` chỉ chấp nhận cặp tồn tại trong canonical evidence.
- Giữ các truy vấn theo một snapshot và danh sách options của câu. Dữ liệu xác thực đã nộp của owner giữ nguyên đáp án, transcript, blank key, câu chèn và provenance. Part 6–7 thiếu refs có limitation. Snapshot thiếu provenance tiếp tục bị chặn.
- Regression bắt lỗi thiếu question refs trên snapshot. Fixtures bao phủ Grammar, Part 5, Part 6 blank/insertion, Part 7 single/multiple, bảng và anchor, legacy, thiếu evidence, dẫn chứng chỉ có trong questionRefs, republish sau submit. HTTP/API cũ vẫn đọc explanation schema v1.

Xem kết quả chạy thực tế tại [R5](R5-backend-verification.md).
