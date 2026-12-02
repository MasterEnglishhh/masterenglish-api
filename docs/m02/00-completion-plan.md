# Hoàn thiện Learner Dashboard M02

Baseline `22103717630fa316bca42ffb06c36b9cc80f3288` từ `origin/dev`. SRS/SDD v5.0 mục M02.01–M02.06 yêu cầu hiển thị học tập, điểm yếu, gợi ý và mục tiêu. Runtime ban đầu lấy phần lớn practice từ GRAMMAR và trả trạng thái chờ migration cho TOEIC dù snapshot M05/M06 đã có dữ liệu Part.

Results mở rộng `PracticeSummaryRequested` bằng số liệu tổng hợp từ attempt và snapshot. Dashboard giữ contract cũ, dùng các trường bổ sung cho ba category, từng kỹ năng TOEIC, weakness và xu hướng mục tiêu. Practice và Learning cung cấp kiểm tra eligibility có giới hạn cho recommendation. M02 dùng schema hiện có.

Xem [API contract](01-dashboard-api-contract.md) và [bằng chứng](02-acceptance-evidence.md).
