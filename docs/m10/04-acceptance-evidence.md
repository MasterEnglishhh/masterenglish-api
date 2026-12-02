# Bằng chứng nghiệm thu M10

Baseline `2210371`. Xác minh API learner/admin, chương trình REVIEW_DUE và DAILY_GOAL, opt-in, content event, dispatch, retry, claim/lease và upgrade V33 → V34. Ca quota dùng PostgreSQL và mailer giả, có kiểm tra nhiều worker cùng cấp lượt.

Quality gate của bản M02/M10 trước bản sửa lease đạt trong 30 phút 21 giây. Trong 1.234 test của 193 suite, 1.226 pass, 0 fail và 8 skip. Migration được kiểm tra trên PostgreSQL mới và DB V33 đã có notification, delivery và bản ghi outbox chưa xử lý. Chi tiết các ca skip có trong [báo cáo tổng hợp](../reports/M10_M2_FINAL_REPORT.md).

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

## Bản sửa lease tại ranh giới dispatch

Baseline feature `d75ceb1`, dev `2210371`. Trước bản sửa, thời gian chờ lock và kiểm tra điều kiện tiêu thụ lease dùng cho SMTP. Worker khác có thể reclaim khi SMTP đang xử lý. Bản sửa kiểm tra đồng hồ sau lock và sau gate, rồi commit việc gia hạn một lần cùng quota và attempt count trước khi gửi. V34 giữ nguyên.

Các ca hồi quy mới dùng `MutableClock`, PostgreSQL Testcontainers và mailer giả.

- Authorize ở T+55 giây giữ lease đến T+115 giây. Worker thứ hai ở T+61 giây bỏ qua delivery trong lúc SMTP đang chờ. Mailer kiểm tra transaction đã đóng.
- Authorize hết hạn đúng T+60 giây sau khi giữ quota rollback cả hai bộ đếm. Worker sau reclaim và gửi với một attempt.
- Kiểm tra clock sau khi PostgreSQL xác nhận transaction authorize đang chờ lock delivery.
- Hai worker cùng gửi cho một learner chỉ dùng một lượt khi quota cá nhân là một. Ca cạnh tranh quota global, token cũ, retry và phục hồi lease vẫn chạy.
- Chuyển sang quiet hours hoặc qua 00:00 UTC trong lúc giữ quota khiến worker xét lại đơn gửi khi claim hết hạn.

Chạy tập trung `EmailDeliveryWorkerIntegrationTests` và `EmailDeliveryWorkerImplTests` trên Java 21 và PostgreSQL Testcontainers. Kết quả **34 pass, 0 fail, 0 skip**, gồm 27 ca integration và 7 ca unit.

Quality gate `gradlew.bat spotlessCheck check bootJar --no-daemon` đạt trong 31 phút 46 giây. Full suite gồm 193 suite và 1.240 test, với **1.232 pass, 0 fail, 0 error, 8 skip**. Bảy ca schema đề xuất đã được thay thế từ baseline. Ca browser smoke M07 yêu cầu `M07_BROWSER_SMOKE`. Git diff xác nhận toàn bộ migration, gồm V34, giữ nguyên so với bản M02/M10 trước khi sửa lease.
