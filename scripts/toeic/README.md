# Dữ liệu ETS 2026 local

Công cụ offline miễn phí. Giữ nguồn, OCR thô và corrections riêng; không đưa
nội dung sách, credential hoặc ảnh OCR toàn trang vào Git. Không dùng script
seed/TTS/SQL cũ để thay dữ liệu thật hoặc bỏ qua CMS.

Dùng Python 3.11 trong môi trường riêng; dependencies ở `requirements.txt`.
Tesseract local phải có `eng`/`vie`; phiên bản và hash language pack được ghi
vào checkpoint. Hai worker dùng process riêng vì PDFium không thread-safe.

```powershell
.local\toeic-ocr-venv\Scripts\python.exe -B -m unittest discover -s scripts/toeic -p 'test_*.py' -v
.local\toeic-ocr-venv\Scripts\python.exe scripts/toeic/extract_ets2026.py inventory '../docs/tài liệu toeic' --output .local/toeic/ets2026/inventory.json
.local\toeic-ocr-venv\Scripts\python.exe scripts/toeic/extract_ets2026.py extract '../docs/tài liệu toeic/ETS 2026- RC.pdf' --output .local/toeic/ets2026/pages/rc --tesseract .local/tesseract/tesseract.exe --pages 3 26 27
.local\toeic-ocr-venv\Scripts\python.exe scripts/toeic/extract_ets2026.py lc-media --pages .local/toeic/ets2026/pages/lc --images .local/toeic/ets2026/media/images --output .local/toeic/ets2026/lc-media.json --tesseract .local/tesseract/tesseract.exe
.local\toeic-ocr-venv\Scripts\python.exe scripts/toeic/extract_ets2026.py rc-stimuli --pages .local/toeic/ets2026/pages/rc --output .local/toeic/ets2026/rc-stimuli --tesseract .local/tesseract/tesseract.exe --workers 3
.local\toeic-ocr-venv\Scripts\python.exe scripts/toeic/normalize_ets2026.py --input .local/toeic/ets2026/pages --output .local/toeic/ets2026/key-drafts
.local\toeic-ocr-venv\Scripts\python.exe scripts/toeic/normalize_ets2026.py assemble --base .local/toeic/ets2026
.local\toeic-ocr-venv\Scripts\python.exe scripts/toeic/import_ets2026.py --tests 1
.local\toeic-ocr-venv\Scripts\python.exe scripts/toeic/verify_ets2026.py --tests 1
```

`import_ets2026.py` mặc định chỉ cho phép loopback; staging cần opt-in origin HTTPS
chính xác bằng `--staging-origin`. Credential đọc từ `.local/accounts.env` (hoặc
`ETS_ADMIN_EMAIL`/`ETS_ADMIN_PASSWORD`), state tiếp tục được gắn với origin đích.
Mặc định giới hạn 100 yêu cầu upload/giờ/tài khoản; nhập theo đợt hoặc dùng hạn
mức cấu hình đã được người vận hành thống nhất. Không dùng state/UUID local cho
staging. Học liệu `media_asset_id: "file:<filename>"` được resolve từ media READY
của môi trường đích, không sửa payload nguồn tại chỗ.

`verify_ets2026.py` kiểm thử `start` idempotent, ẩn đáp án/lời giải/transcript trước nộp bài, autosave + replay + `409 VERSION_CONFLICT`, Range/CORS media từ MinIO local, chấm điểm đúng/sai/bỏ trống, giải thích 200 câu và transcript 23 nhóm LC.

Các bộ ETS 2026 được import với `set.time_limit_minutes = 120`. Bộ đã publish được script bỏ qua; nếu cần sửa thời gian của bộ cũ, tạo revision mới qua CMS, validate/submit/approve/publish. Đây là thời gian cấu hình bộ đề: backend hiện chỉ nhận `PRACTICE`, tạo `deadlineAt = null`; `EXAM` chưa được hỗ trợ, nên chưa tự nộp sau 120 phút. Lượt làm đã tạo giữ nguyên snapshot.

Bỏ `--pages` để lấy đủ PDF. Mỗi trang có checkpoint theo SHA256 nguồn, trang,
engine, language pack và DPI. Chạy lại tái sử dụng checkpoint khớp; cấu hình
hoặc nguồn đổi thì trích lại. File JSON ghi nguyên tử; file OCR lỗi không trở
thành checkpoint thành công. Output phải nằm ngoài thư mục nguồn.

PDF có text dùng native text kèm tọa độ rectangle; PDF scan render 300 DPI,
lưu PNG/TSV và word box/confidence. Confidence thấp được giữ để đối soát,
không bỏ chữ hoặc suy đoán nội dung. Chưa được coi output là dữ liệu đã duyệt.

Xem [quy trình bàn giao staging](../../docs/toeic/STAGING_DATA.md) và
[phạm vi nghiệm thu](../../docs/reports/ets2026-implementation-validation.md).
