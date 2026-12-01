# R3 · Giảm thiểu dữ liệu nhận dạng trong học liệu

`AiPromptBuilder` từng từ chối toàn bộ email cùng với UUID và token. Passage thư tín hợp lệ bị loại kể cả khi source đã có grant.

- Sau ownership, submitted và content permission, `AiContextSanitizer` sao chép context và duyệt object, array và text. Các email được thống nhất bí danh `[email-n]` trong một lượt. Domain chuẩn hóa chữ thường, local part giữ nguyên. Mapping chỉ tồn tại trong bộ nhớ của preflight. Key và anchor được giữ nguyên, dữ liệu nhạy cảm trong hai trường này làm preflight thất bại.
- UUID, trường nội bộ, session/storage fields, mẫu credential, URL và mẫu số điện thoại nhận diện được được xử lý fail-closed. Câu hỏi nhắm tới chi tiết chính xác của địa chỉ hoặc hai option bị nhập làm một sau khi ẩn danh bị từ chối. Snapshot không bị thay đổi. Validator kiểm tra mẫu nhạy cảm trong output.
- Prompt v2 giữ học liệu ở vai trò dữ liệu, hướng dẫn không suy đoán giá trị gốc, không đổi đáp án và không tạo link hoặc hành động. Kết quả phải qua schema, sealed answer và evidence allowlist.
- Regression bao gồm aliases lặp và phân biệt ở passage, option và canonical explanation, nested data, secret, UUID, signed URL, phone và nội dung injection. HTTP mock kiểm tra trực tiếp JSON body sau chuẩn bị. Từ chối mẫu có thể bắt nhầm nội dung được phép. Phát hiện theo mẫu có giới hạn đối với PII ít cấu trúc, cách diễn đạt mới và injection; vẫn cần duyệt học liệu và phạm vi grant.

Xem kết quả chạy thực tế tại [R5](R5-backend-verification.md).
