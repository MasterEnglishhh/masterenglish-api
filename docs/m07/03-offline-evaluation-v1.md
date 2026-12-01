# Đánh giá offline M07 v1

## Mục đích

Harness đánh giá hồi quy cấu trúc cho M07 dùng dữ liệu synthetic và `DeterministicMockAiGeneration`. Nó kiểm tra ba cách cấp ngữ cảnh A, B và C trên cùng từng fixture, không gọi provider thật và không tạo chi phí.

## Dataset và biến thể

Dataset `synthetic-v1` nằm trong `AiTutorEvaluationHarnessTests`, gồm ba câu trắc nghiệm có hai phương án.

| Fixture | Nhóm câu hỏi |
| --- | --- |
| `grammar-subject-agreement` | Grammar |
| `toeic-part-2` | TOEIC Part 2 |
| `toeic-part-7` | TOEIC Part 7 |

| Biến thể | Ngữ cảnh cấp cho prompt router |
| --- | --- |
| A | Prompt và các phương án |
| B | Prompt, các phương án và nhãn đáp án chuẩn đã seal |
| C | Trusted context đầy đủ, gồm lựa chọn người học, lời giải chuẩn, transcript hoặc đoạn đọc và dẫn chứng nếu có |

Mỗi fixture chạy cả A, B và C qua `AiPromptBuilder`, prompt version `aitutor-v1` và mock model `evaluation-mock-v1`, tổng cộng chín phép đo. Harness ghi bảng kết quả vào `build/reports/aitutor/evaluation-v1.md`, sắp theo fixture và biến thể.

## Chỉ số tự động

- Phản hồi là JSON object
- Nhãn trong `optionAnalysis` thuộc phương án của fixture đầy đủ
- B và C xác minh `verifiedCorrectOptionLabel` khớp đáp án đã seal
- B và C chạy `AiOutputValidator` với trusted context đầy đủ
- Latency, input tokens, output tokens và chi phí micro-unit được ghi theo từng phép đo

Mock trả token và chi phí bằng 0. Biến thể A không có đáp án chuẩn, nên harness ghi rõ trạng thái không thể kiểm tra consistency thay vì suy diễn kết quả.

## Rubric đánh giá thủ công với provider thật

Khi có provider, dataset được phép xử lý và môi trường kiểm soát, người đánh giá chấm từng phản hồi theo năm tiêu chí dưới đây.

| Tiêu chí | Cách chấm |
| --- | --- |
| JSON Schema validity | Phản hồi qua validator và không có trường ngoài allowlist |
| Answer consistency | Không mâu thuẫn nhãn đáp án từ snapshot đã seal |
| Groundedness | Dẫn chứng, nhãn phương án và giới hạn ngữ cảnh có nguồn trong trusted context |
| Explanation quality | Đủ rõ để người học hiểu lựa chọn đúng, sai hoặc bỏ trống |
| English knowledge correctness | Quy tắc ngữ pháp, từ vựng và diễn giải TOEIC đúng theo rubric chuyên môn |

Các chỉ số latency, token và chi phí khi đó lấy từ metadata provider đã persist. Chưa có điểm chất lượng, benchmark hoặc kết quả provider thật trong báo cáo này.
