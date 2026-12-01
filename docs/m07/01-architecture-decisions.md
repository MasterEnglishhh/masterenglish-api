# Quyết định thiết kế

```mermaid
flowchart LR
    Web["Web · Review và Admin"] -->|REST| Tutor["Spring Boot · AI Tutor"]
    Tutor -->|Query đồng bộ| Results["Results · Snapshot đã nộp"]
    Tutor -->|Query đồng bộ| Content["Content · Quyền nguồn"]
    Tutor -->|Query đồng bộ| Catalog["Grammar và Vocabulary"]
    Tutor -->|Giữ chỗ và ghi kết quả| Pg["PostgreSQL · Usage, quota, feedback"]
    Tutor -->|Sau khi commit giữ chỗ| Provider["Adapter Java · LLM qua HTTPS"]
```

1. Web gọi module aitutor trong ứng dụng Spring hiện hành. Adapter Java thực hiện một lượt gọi HTTPS. Dùng port common.ai.AiGeneration để có thể kiểm thử mock và thay cấu hình provider mà vẫn giữ quy tắc ArchUnit.
2. Results cung cấp query đồng bộ qua EventReply. Chỉ payload cho model và các tham chiếu nội bộ được trả cho caller. Provider chỉ nhận phần dữ liệu đã giảm thiểu. Content kiểm tra quyền hiện hành, kể cả dependency. Mặc định nguồn mới chưa cấp phép. Legacy không có provenance bị từ chối.
3. PostgreSQL ghi một hàng cho mỗi request, khóa duy nhất (user_id,idempotency_key). View ai_daily_usage tổng hợp theo ngày UTC và theo học viên/toàn hệ thống. Ledger có thể tính lại từ từng reservation. Một hàng policy là mutex giao dịch ngắn chung cho hai cấp quota, kể cả khi đổi ngày. Phương án này phù hợp giới hạn ba lượt song song.
4. RESERVED giữ ngân sách và chưa cho phép gửi. PROCESSING được commit trước khi gọi mạng. Finalize chuyển SUCCEEDED, FAILED hoặc UNCERTAIN một lần. Đọc lại hoặc reserve mới dọn lease quá hạn theo lô 64. RESERVED hết lease trả tiền giữ chỗ; PROCESSING hết lease ghi trần token/chi phí bảo thủ và không tự gửi lại. Ghi usage về ngày UTC ban đầu. Không bảo đảm exactly-once ở provider.
5. Thu chi phí theo micro-USD nguyên, làm tròn lên từ đơn giá trên một triệu token theo version tại lúc reserve. Production cần cấu hình giá và ngân sách rõ ràng. Mock miễn phí, không suy luận chất lượng ngôn ngữ từ mock.
6. Chặn quá tải trước truy vấn bằng semaphore không đợi. Các transaction khác nhau cho reserve, dispatch và finalize; Spring open-in-view=false. Worker của Modulith không thực hiện cuộc gọi LLM.
7. Cờ master, cấu hình provider, flag và quyền học liệu có vai trò độc lập. Tắt flag chặn dispatch mới. Kết quả đã ghi phải qua quyền hiện tại. Chỉ render văn bản và link do ứng dụng xác định.
