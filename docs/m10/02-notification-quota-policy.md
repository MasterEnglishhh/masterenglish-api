# Notification quota theo ngày UTC

V34 thêm policy singleton và bộ đếm theo UTC. Mặc định email 3 lần/người, in-app 10 mục/người, email 1.000 lần toàn hệ thống mỗi ngày. Admin có thể đổi policy. Các mức tối đa tương ứng là 100, 1.000 và 1.000.000. Giá trị 0 tắt cấp lượt tương ứng. Minimum gap của reminder rule tiếp tục dùng theo người và rule.

- In-app đếm delivery được tạo. Nếu hết quota, bỏ kênh in-app. Nếu người nhận còn chọn email, giữ email pending để kiểm tra khi gửi. Nếu các kênh đều không đủ điều kiện thì không giữ notification trống.
- Email đếm từng lần được phép dispatch, kể cả retry, SMTP timeout hoặc kết quả không rõ. Trước SMTP, worker khóa delivery rồi khóa preference, rule hoặc publication cần kiểm tra, đọc policy dưới shared lock, đặt chỗ global và ghi usage của người nhận. Cập nhật policy khóa cùng hàng theo chế độ exclusive. Quota và số lần thử được ghi trong cùng transaction.
- Quota email hết được đóng FAILED với `EMAIL_QUOTA_EXCEEDED` và không tăng số SMTP attempt. Quota không dùng cho SECURITY, SYSTEM hoặc các luồng OTP M01. Lần V34 đầu không backfill các SMTP attempt đã xảy ra vì dữ liệu trước đó chỉ đếm claim. Phần quota ghi nhận bắt đầu từ lúc áp dụng policy.
- Email kiểm tra ACTIVE/verified, địa chỉ hiện hành, email opt-in, content opt-in, rule và quyền xuất bản tương ứng. Quiet hours dùng timezone người học và khoảng nửa kín [start,end); hỗ trợ qua nửa đêm. Hoãn tối đa mỗi bước 15 phút trong ngày học hiện hành với reminder hoặc trong 24 giờ kể từ khi tạo CONTENT_NEW. Sau thời hạn thì đóng bằng lý do cụ thể.
- Ranh giới dispatch là commit transaction chứa quyết định, usage và attempt count. Worker gọi SMTP sau commit. Email đã sang SMTP có thể được gửi lại nếu claim hết hạn sau timeout hoặc không ghi được SENT. Retry tiếp tục theo 1/5/30 phút và tính quota như lần gửi mới. SMTP giữ bảo đảm at-least-once.

Xem [API quản trị](03-api-contract.md) và [bằng chứng](04-acceptance-evidence.md).
