# API quản trị quota M10

Các endpoint dưới `/api/v1/admin/notifications` dùng role SYSTEM_ADMIN. PUT yêu cầu CSRF của phiên.

| Method | Đường dẫn | Phản hồi |
| --- | --- | --- |
| GET | /policy | Ba số nguyên `userDailyEmailLimit`, `userDailyInAppLimit`, `globalDailyEmailLimit`. |
| PUT | /policy | Body đủ ba số nguyên trong giới hạn đã công bố, trả policy đã lưu. Thiếu, âm hoặc vượt giới hạn trả 400. Audit có actor và policy trước/sau. |
| GET | /usage | `utcDay`, `inAppCreated` và `emailDispatches`. Email usage đếm lần dispatch đã cấp quyền, gồm retry. |

Các endpoint rule, feed, unread, deliveries và history giữ contract. Hậu kiểm điều kiện gửi có thể trả `FAILED` và `lastFailureCode` như `EMAIL_QUOTA_EXCEEDED`, `EMAIL_OPTED_OUT`, `RECIPIENT_CHANGED`, `RULE_DISABLED`, `CONTENT_UNAVAILABLE` hoặc `STALE_NOTIFICATION`. Dữ liệu usage và policy không có địa chỉ nhận. Web admin cần tích hợp màn hình policy/usage nếu cần hiển thị hai API này.

Xem [quota policy](02-notification-quota-policy.md).
