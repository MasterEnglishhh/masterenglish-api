# Thông báo lần công bố đầu tiên

Baseline `2210371`. Content tiếp tục phát `DeckFirstPublished` với listener ID cũ `notifications.deck-first-published`. Grammar Lesson và Practice Set phát `ContentFirstPublished` qua Modulith, listener `notifications.content-first-published`. Payload có item/revision ID, loại, tiêu đề và category. Dedupe vẫn theo user, loại nội dung và item ID, giữ nguyên key Deck ngay cả khi handler generic nhận Deck.

Chỉ lần công bố thủ công đầu tiên tạo event. Listener kiểm tra revision và writer đọc lại quyền công bố dưới shared lock. Batch keyset giới hạn số preferences mỗi trang và transaction ghi từng người. Identity lọc learner ACTIVE, verified và loại admin. Writer đọc lại preference dưới lock trước tạo in-app hoặc email. Lần republish, replay, nguồn bị thu hồi và seed/import ngoài policy không phát thêm thông báo.

URL nội bộ dùng `/learn/vocabulary?deck=…`, `/learn/grammar?lesson=…` hoặc danh mục `/learn/toeic`, `/learn/vocabulary`, `/learn/grammar` theo category của Practice Set. Web hỗ trợ catalog và lesson/deck links; chọn thẳng Practice Set cần hợp đồng Web riêng.

M10.07 được kiểm qua integration tests về publication thủ công, dedupe và late revoke. Xem [kết quả](04-acceptance-evidence.md).
