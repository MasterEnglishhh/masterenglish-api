# Bằng chứng nghiệm thu M02

Baseline `2210371`. Các ca Dashboard xác minh quyền LEARNER, số liệu Vocabulary/SRS, ngày và timezone, mục tiêu và cách ly lỗi Notifications. Ca M05 tích hợp đọc full TOEIC lẫn Vocabulary đã seal. Unit regression kiểm tra 19/20 câu, 70%, per-Part scope và tie-break.

Quality gate local `spotlessCheck check bootJar` đạt trong 30 phút 21 giây. Trong 1.234 test của 193 suite, 1.226 pass, 0 fail và 8 skip. Chi tiết các ca skip có trong [báo cáo tổng hợp](../reports/M10_M2_FINAL_REPORT.md).

Các giới hạn còn lại gồm chưa có baseline current TOEIC score hoặc Study Schedule, cần tích hợp các trường và bộ lọc mới trong Web và đo trên staging. Xem [contract](01-dashboard-api-contract.md).

## Ma trận thực thi

| Mã | Nghiệp vụ | Test chính |
| --- | --- | --- |
| M02.01 | Số nghĩa đã học, mastered, từ đã lưu | DashboardControllerIntegrationTests |
| M02.02 | Thống kê Vocabulary, Grammar, TOEIC, tách Listening/Reading và lịch sử theo snapshot | UnifiedEngineRegressionTests, DashboardControllerIntegrationTests |
| M02.03 | Hàng ôn tới hạn theo deck và SRS | DashboardControllerIntegrationTests, ReminderPlannerIntegrationTests |
| M02.04 | Topic Grammar và Part TOEIC, ngưỡng/cỡ mẫu và thứ tự | DashboardServiceImplTests, DashboardControllerIntegrationTests |
| M02.05 | Gợi ý nội bộ theo rule, eligibility và quyền xuất bản | DashboardServiceImplTests, DashboardCrossModuleEventsTests |
| M02.06 | Mục tiêu, phút thực tế, streak, ngày còn lại, trend | DashboardServiceImplTests, DashboardControllerIntegrationTests, DailyGoalReminderIntegrationTests |

## Bài đo lịch sử lớn

`M06ReportBudgetTests` dùng 100.000 snapshot TOEIC trên PostgreSQL 17. Hai lần chạy local cùng ghi **34 câu SQL** cho request Dashboard. Đợt tập trung đo **13.986 ms** và lần chạy full suite đo **803 ms**. Test đặt trần 40 câu SQL và xác minh số câu, số đúng cùng tối đa năm bài gần nhất. Cần đo thêm độ trễ với dữ liệu và cấu hình staging.
