# Schema v1
Request learner gồm UUID attemptId, UUID snapshotId, intent dạng enum, language cố định vi. Các trường ngoài DTO bị từ chối qua cấu hình MVC. Header Idempotency-Key bắt buộc.

Kênh Results → AI mang hai phần. providerContext chứa category, Part và question kind, văn bản, options và nhãn đã chọn/đúng, trạng thái bỏ trống/đúng/sai, lời giải chuẩn cùng material, transcript, evidence và limitations khi có. Phần định danh sourceRevisionIds, topicIds và wordSenseIds dành cho Content và recommendation. Trường thiếu phải để trống hoặc mô tả giới hạn. V13 không có revision tin cậy phải từ chối.

Output công khai gồm summary, mistakeAnalysis, correctAnswerReason, optionAnalysis (label,reason), keyConcepts (name,explanation,example), evidenceReferences (materialKey,anchor), learningTip và limitations. Adapter phải xác minh nhãn trên chính snapshot, tham chiếu dẫn chứng và đáp án trước khi ghi. Schema máy đọc được và validator đi kèm mã nguồn prompt. Client nhận JSON an toàn và hiển thị dưới dạng text.

Feedback có UUID requestId và boolean helpful. Recommendation có UUID id và title lấy từ dữ liệu đã xuất bản; provider không tham gia tạo liên kết.

## Trusted context nội bộ v2

Thêm `schemaVersion: 2` và `questionRefs`. Mỗi phần tử của `questionRefs` và `evidence` gồm `materialKey` của snapshot cùng `anchor` (chuỗi hoặc null). `questionRefs` lấy từ `question_snapshot.refs` và xác định phạm vi câu hỏi. `evidence` lấy từ answer key và là tập duy nhất được dùng trong `evidenceReferences` của output. Snapshot thiếu refs cho mảng rỗng, với limitation ở Part 6–7. Giải thích đã lưu giữ nguyên public schema v1. Prompt `aitutor-v2` không thay đổi tài nguyên của bản v1.
