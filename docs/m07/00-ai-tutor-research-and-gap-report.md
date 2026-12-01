# Khảo sát M07
Mốc chuẩn trên main là 599ea088 (API) và 63ec0430 (Web), hai working tree sạch lúc bắt đầu. Tài liệu nghiệp vụ được đọc từ thư mục docs tại workspace. EnglishMaster_SRS_SDD_v5_0 và Use Case v1.2 UC14 yêu cầu giải thích sau khi nộp. Database Design Living v3.0 và docs/database/APPROVED_BASELINE.md là baseline nghiệp vụ. Hai báo cáo kiến trúc cũ mô tả dịch vụ AI stateless qua HTTP. Quyết định mới trong brief thay phương án này bằng module trong JVM với sổ usage bền vững.

| Đầu mối | Hiện trạng trước M07 | Điểm tích hợp |
| --- | --- | --- |
| Results, docs/practice/CONTRACT.md, docs/m05/02-snapshot-json-schemas-v1.md | SnapshotBuilder chốt câu/options, nhóm và bản nguồn. AttemptServiceImpl xử lý nộp và chấm. GET attempt có hành vi theo deadline. | Truy vấn chỉ đọc một câu đã nộp, không gọi luồng load toàn bài hay tự nộp. |
| V13, V25–V28, DATA_DICTIONARY, SCHEMA_CONTRACTS | Bản backfill có câu hỏi/đáp án, có thể thiếu bản nguồn. | Giữ lịch sử, chặn gửi khi không chứng minh được quyền. |
| Content, revision_dependencies, content_source_links | ACTIVE hoặc quyền hiển thị không cấp quyền xử lý bên ngoài. M08 quản lý nguồn và thu hồi. | Kiểm tra nguồn và dependency ghim cho từng request, replay và feedback. |
| Grammar, Vocabulary, M06 | Có danh mục đã xuất bản, metadata snapshot, kết quả và sổ lỗi sai. | Chỉ đọc để tạo gợi ý. |
| AdminSystemServiceImpl, V9, docs/admin/CONTRACT.md | Seed AI bật, update trả conflict, quota trả rỗng. | Tắt riêng AI trong V33, nối quyền SYSTEM_ADMIN, audit và usage thật. |
| Web, ADMIN_API_CONTRACTS, UI_STYLE_GUIDE, CLOUDFLARE_PAGES | Review đã hiển thị lời giải chuẩn, có requestJson/CSRF và static export. AI Tutor là placeholder. | Tích hợp ở review và giữ nguyên đường proxy công khai /api. |
| build.gradle, docs/ARCHITECTURE.md, ArchitectureTests, LayerArchitectureTests | Java 21, hai mapper Jackson, Spring Data, modulith events, cấm JDBC trong business service. | Repository JPA và synchronous EventReply, adapter sau port. |
| M05 benchmark | Bốn ngưỡng p95 chưa đạt ở lần đo trong báo cáo M05. | Phân biệt smoke cục bộ với sign-off tải triển khai. |

Xem CONTRACT.md cho API và quyết định xử lý các trạng thái mơ hồ.
