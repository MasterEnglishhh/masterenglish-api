# R1 · Vòng đời quyền xử lý AI

V33 có cột grant mặc định false. Model ContentSource trước đây không quản lý cột này, nên update source giữ lại grant khi license hoặc permission note thay đổi. Các tuyến truy cập dựa trên permission query vẫn đúng, nhưng có thể đọc một grant cũ.

- Source kiểm tra và thay đổi gồm `ContentSource`, `ContentSourceRepository`, `ContentRevisionRepository`, `ContentAuthoringServiceImpl`, tuyến Admin/ContentEvents và `AiRequestLedger`.
- `PUT /api/v1/admin/content/sources/{id}/ai-permission` yêu cầu SYSTEM_ADMIN và lý do. Update thông thường chỉ thu hồi khi căn cứ thực sự đổi. Title giữ grant, chuyển lại ACTIVE cần quyết định mới.
- Grant và update cùng khóa hàng nguồn. Trước dispatch, ledger khóa chia sẻ item, media và nguồn trong đồ thị revision rồi kiểm tra quyền trước commit PROCESSING. Feedback cũng kiểm tra quyền dưới lock. Payload được gửi ngoài transaction.
- Test tái hiện và acceptance gồm nguồn mặc định deny, phân quyền endpoint, no-op update, thay license, chuyển ARCHIVED và ACTIVE, manual revoke và audit; test permission đồ thị kiểm tra dependency và media. Test replay/feedback kiểm tra quyền sau thu hồi.
- Hàng audit và cột quyền hiện có đáp ứng actor, timestamp và lý do. Bản sửa không cần migration mới. Thu hồi sau commit PROCESSING chặn công bố và truy xuất khi quyền không còn hợp lệ. Provider có thể đã nhận dữ liệu của lượt trước đó.

Xem kết quả chạy thực tế tại [R5](R5-backend-verification.md).
