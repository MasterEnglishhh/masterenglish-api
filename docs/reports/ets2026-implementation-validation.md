# Phạm vi bàn giao code và nghiệm thu ETS 2026

Ngày cập nhật: 2026-12-06.

## Kết quả local đã thực hiện

- Import/publish đủ 10 bộ ETS, 2.000 câu; media được upload qua CMS và đọc từ
  MinIO HTTPS local. Bản trích ban đầu có 631 media; một ảnh bảng giữ dấu khoanh
  được bổ sung sau, nên gói chuyển bản cuối cần 632 file.
- Sửa học liệu Part 6–7 theo ảnh nguồn và giữ văn bản có cấu trúc; dùng một ảnh
  bảng khảo sát khi dấu khoanh là dữ kiện bắt buộc. Không chuyển cả bài đọc sang ảnh.
- Riêng lượt cuối, publish 145 revision nhóm học liệu và 45 revision câu hỏi;
  47 trong 48 ghi nhận cần sửa, 1 mục báo nhầm được giữ nguyên.
- Kiểm tra 9 lượt learner mới: 171 nhóm học liệu, 630 câu hỏi/phương án và 630
  đáp án chấm điểm khớp bản đã đối chiếu. Test 01 giữ bản đã được chấp nhận.
- FE đã được kiểm tra thủ công trên local trong các phiên nghiệm thu; các sửa
  phím tắt, nhãn phương án, tham chiếu, phiếu trả lời và cap ảnh 500px được giữ lại
  sau khi đồng bộ staging. Phần làm đẹp lại tài liệu mới chỉ thảo luận, chưa làm.

## Phạm vi của PR

Backend cung cấp công cụ extraction/normalization/import/verification, kiểm thử
synthetic, cấu hình hạn mức upload và MinIO local. Frontend cung cấp các sửa
luồng làm bài, hiển thị học liệu và kết quả responsive. Hai PR không mang nội
dung đề/media/credential hoặc DB của local lên Git.

Nguồn, OCR thô, corrections có nội dung đề, artifact JSON, UUID/revision và log
nghiệm thu chi tiết được giữ riêng ngoài Git. Người vận hành chuyển gói đã đối
chiếu sang backend staging theo [runbook](../toeic/STAGING_DATA.md).

## Kiểm tra code

- Python ETS: 79 test local pass, gồm tổng hợp bảng/blank/insertion, checkpoint,
  import idempotency, workflow publish, target/state isolation, media alias và
  phát hiện thiếu Range/CORS/kết quả. Một số test đọc artifact local sẽ skip khi
  không có dataset riêng; kiểm thử synthetic vẫn chạy trong CI.
- FE: 405 test, TypeScript, build Pages và standalone pass ở lượt bàn giao.
  Lint không có lỗi; các cảnh báo max-lines hiện có được báo trong PR.
- Java có test riêng cho biên cấu hình upload, fallback 100 khi cấu hình không
  dương, và giữ giới hạn 3 yêu cầu đang mở. Kết quả integration/build và giới hạn
  môi trường được ghi chính xác trong PR, không suy ra từ việc compile thành công.

## Điều chưa được khẳng định

Kết quả local không chứng minh staging đã có cùng dữ liệu. Trước lúc chuyển gói,
đăng nhập admin/learner staging thành công và danh sách TOEIC published đang trống.
Chỉ xác nhận staging sẵn sàng cho nhóm khi import/publish và nghiệm thu staging
đã hoàn tất. Lượt làm cũ giữ snapshot cũ; lời giải chưa được biên tập lại toàn bộ.
