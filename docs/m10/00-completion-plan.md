# Hoàn thiện Notifications M10

Baseline `22103717630fa316bca42ffb06c36b9cc80f3288` từ `origin/dev`. SRS/SDD v5.0 mục M10.07–M10.10 yêu cầu thông báo nội dung mới, email delivery và quota. Baseline hỗ trợ Deck, minimum gap theo rule và outbox có lease. Cần mở rộng loại nội dung, hậu kiểm opt-in và giới hạn toàn kênh trước SMTP.

Giữ bản ghi outbox và historical event. Dùng V34 để bổ sung quota, đếm dispatch và kiểm tra một lần cho mỗi claim. Xem [ADR](01-content-notification-adr.md), [quota policy](02-notification-quota-policy.md), [API](03-api-contract.md) và [nghiệm thu](04-acceptance-evidence.md).
