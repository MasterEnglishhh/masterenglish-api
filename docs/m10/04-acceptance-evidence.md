# Bằng chứng nghiệm thu M10

Baseline `2210371`. Xác minh API learner/admin, chương trình REVIEW_DUE và DAILY_GOAL, opt-in, content event, dispatch, retry, claim/lease và upgrade V33 → V34. Ca quota dùng PostgreSQL và mailer giả, có kiểm tra nhiều worker cùng cấp lượt.

Quality gate local `spotlessCheck check bootJar` đạt trong 30 phút 21 giây. Trong 1.234 test của 193 suite, 1.226 pass, 0 fail và 8 skip. Migration được kiểm tra trên PostgreSQL mới và DB V33 đã có notification, delivery và bản ghi outbox chưa xử lý. Chi tiết các ca skip có trong [báo cáo tổng hợp](../reports/M10_M2_FINAL_REPORT.md).

Live SMTP, tải fan-out staging và Web admin policy/usage còn chờ nghiệm thu. Xem [ADR](01-content-notification-adr.md), [quota](02-notification-quota-policy.md) và [contract admin](03-api-contract.md).

## Ma trận thực thi

| Mã | Nghiệp vụ | Test chính |
| --- | --- | --- |
| M10.01 | Feed theo learner và loại | NotificationControllerIntegrationTests |
| M10.02 | Đếm chưa đọc | NotificationControllerIntegrationTests |
| M10.03 | Đánh dấu đã đọc | NotificationControllerIntegrationTests |
| M10.04 | Preferences và cập nhật đồng thời | NotificationPreferencesConcurrencyTests |
| M10.05 | Nhắc thẻ đến hạn | ReminderPlannerIntegrationTests, ReminderPlannerConcurrencyTests |
| M10.06 | Nhắc khi chưa đủ thời lượng mục tiêu | DailyGoalReminderIntegrationTests |
| M10.07 | Thông báo lần đầu, dedupe, replay, revoke và giới hạn in-app | ContentNewNotificationIntegrationTests |
| M10.08 | Hậu kiểm preference/địa chỉ/rule, quiet hours, retry và lease trước SMTP | EmailDeliveryWorkerIntegrationTests, EmailDeliveryWorkerImplTests |
| M10.09 | Theo dõi trạng thái delivery và lỗi đã ghi | AdminNotificationControllerIntegrationTests |
| M10.10 | Quota theo UTC, budget retry, concurrent SMTP, quyền admin và audit | EmailDeliveryWorkerIntegrationTests, AdminNotificationControllerIntegrationTests, NotificationQuotaUpgradeTests |
| M10.11 | Lịch sử learner và admin, loại SECURITY khỏi lịch sử học tập | NotificationControllerIntegrationTests, AdminNotificationControllerIntegrationTests |
