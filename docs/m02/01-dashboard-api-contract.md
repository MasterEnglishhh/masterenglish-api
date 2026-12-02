# API Dashboard M02

`GET /api/v1/dashboard` vẫn yêu cầu LEARNER. Dashboard lấy user ID từ phiên và chỉ đọc. Các counter `submittedPracticeAttempts`, `inProgressPracticeAttempts` và `averagePracticeScorePercent` ở cấp cũ vẫn thuộc Grammar.

- `practiceStatistics.categories` có VOCABULARY, GRAMMAR và TOEIC. Mỗi mục có số attempt đã nộp và đang làm, số câu đúng/sai/bỏ trống, accuracy có thể null, cỡ mẫu, trạng thái và tối đa năm bài đã nộp gần nhất.
- `practiceStatistics.toeicListening` và `toeicReading` đếm attempt khác nhau theo scope và tính accuracy theo tổng câu trong scope. Một full test có thể xuất hiện ở cả hai. `averageAccuracyPercent` là giá trị tương thích với `accuracyPercent`. Mẫu từ 1 đến 19 có trạng thái INSUFFICIENT_DATA, từ 20 là READY, mẫu rỗng là NO_DATA.
- `recentAttempts` gồm tối đa năm bài đã nộp của các category, sắp xếp theo thời điểm làm xong và ID. Thêm `category`, `partNumbers`, `accuracyPercent` và `effectiveFinishedAt`. `score` giữ theo phiên bản chấm điểm đã lưu.
- `weaknessAnalysis.*.weakParts` được giữ cho client cũ. `weakToeicParts` bổ sung Part ID, số câu, số đúng, accuracy và kỳ 30 ngày. Các scope độc lập. Ngưỡng là mẫu tối thiểu 20 câu và tỷ lệ đúng dưới 70%. Làm tròn để hiển thị theo Results. Thứ tự accuracy tăng, cỡ mẫu giảm, Part number tăng.
- `studyPlan.goalProgress` gồm ngày hoạt động, ngày còn lại đến mục tiêu, số attempt đã nộp, accuracy Listening/Reading và so sánh hai kỳ 30 ngày. `studySession` tiếp tục lấy thời lượng thực từ study session. Điểm TOEIC hiện tại là null khi thiếu baseline, lịch học vẫn chờ chức năng riêng.
- Recommendations kiểm tra danh mục TOEIC theo Part, Vocabulary availability và tối đa 10 mistake đang ACTIVE. Tối đa sáu mục, URL nội bộ duy nhất. Repo Web hiện có `/learn/toeic`, `/learn/results` và `/learn/vocabulary`. Chuyển thẳng tới filter Part, sổ lỗi hoặc Vocabulary set cụ thể cần tích hợp Web sau. Recommendation Vocabulary xét tối đa năm set trong catalog, có thể bỏ qua set đủ điều kiện ở trang sau.

Các trường bổ sung tương thích với validator hiện hành trong `dashboard-client.ts`. API giữ trạng thái `notificationSummary.available=false` nếu truy vấn thông báo lỗi.
