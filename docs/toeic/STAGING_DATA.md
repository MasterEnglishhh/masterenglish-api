# Bàn giao dữ liệu ETS cho môi trường test chung

## Code và dữ liệu là hai lần phát hành riêng

Hai PR backend/frontend chỉ phân phối mã nguồn, kiểm thử và hướng dẫn. PostgreSQL,
object storage, tài khoản, phiên và lượt làm local không tự đi theo Git.
Không commit đề, audio/ảnh, corrections có nội dung sách, file `.env`, cookie,
khóa TLS hoặc URL ký tạm vào repo công khai.

Môi trường test chung được chọn là frontend
`https://staging.masterenglish-web.pages.dev`, dùng Pages Function `/api/*` để
truy cập backend staging. Không thay `BACKEND_URL` sang production để thử nhập đề.

## Gói dữ liệu riêng

Gói chuyển dữ liệu cần chứa:

- `exports/test-01.json` đến `test-10.json`: bản QUESTION_BANK đã nghiệm thu.
- `canonical/`: dữ liệu đối soát dùng cho verifier.
- `media/`, `media-manifest.json`: tên file, MIME, kích thước và SHA-256.
- `validation.json`: đủ 10 đề, 2.000 câu, không có lỗi blocking.
- `corrections.json` và manifest phiên bản/checksum để truy vết bản sửa OCR.

Không mang `import-state.json` của local sang staging. State mới gắn với origin
đích và lưu UUID được backend staging cấp. Công cụ từ chối dùng state đã gắn
origin khác hoặc state cũ chưa gắn origin nhưng đã chứa ID local cho staging.

Các audio/ảnh chuẩn dùng tên file để backend tìm media đã upload. Đối với học liệu
IMAGE có `media_asset_id`, gói di chuyển dùng `file:<filename>`; importer chỉ thay
bằng UUID đích sau khi media tương ứng có trạng thái READY. Không dùng UUID local.

## Chuẩn bị backend trước khi nhập

1. Deploy backend có workflow import/duyệt/publish và frontend trỏ đúng backend đó.
2. Kiểm tra tài khoản quản trị có quyền phù hợp; dùng tài khoản learner riêng để
   nghiệm thu. Lưu credential vào file ngoài Git, không đưa vào lệnh hoặc PR.
3. Kiểm tra quota storage và khả năng upload/read media từ trình duyệt staging.
4. Mặc định tối đa 100 yêu cầu upload/giờ/tài khoản, 3 yêu cầu đang mở. Khi nạp
   toàn bộ media, người vận hành có thể tạm đặt
   `app.media.upload.max-hourly-requests-per-actor=1000` trong cửa sổ nhập đã thống
   nhất, rồi trả về 100. Nếu giữ mặc định, nhập theo nhiều đợt và tiếp tục bằng
   state; không tạo thêm tài khoản để lách giới hạn.

Profile `staging` có cấu hình cửa sổ nhập riêng:
`app.media.upload.max-hourly-requests-per-actor=${ETS_MEDIA_UPLOAD_HOURLY_LIMIT:100}`.
Người vận hành thêm `staging` vào danh sách profile đang dùng của **backend
staging**, rồi restart/redeploy; không thay thế các profile hiện có nếu chúng
đang cung cấp cấu hình khác. Production không kích hoạt profile này nên vẫn
giữ mặc định 100. Khi cần nhập nhiều media, truyền `ETS_MEDIA_UPLOAD_HOURLY_LIMIT=1000`
vào container API staging. Sau đợt nhập, đặt lại thành `100` và restart,
hoặc tắt profile staging nếu nó chỉ được bật cho cửa sổ nhập.

Không import bằng SQL hoặc restore cả DB local lên môi trường chung. Những thao
tác đó có thể ghi đè người dùng/lịch sử và bỏ qua vòng đời media, validation,
review, publish của CMS.

## Chạy importer với origin staging được chỉ định

Mặc định công cụ vẫn chỉ chấp nhận loopback. `--staging-origin` là opt-in rõ ràng
cho đúng origin HTTPS đã được giao. Không dùng cờ này với production.

Ví dụ PowerShell, sau khi giải nén gói riêng và kiểm tra checksum:

```powershell
$repoRoot = (Get-Location).Path
$pythonExe = Join-Path $repoRoot '.local/toeic-ocr-venv/Scripts/python.exe'
$accountsFile = Join-Path $repoRoot '.local/staging-accounts.env'
$bundleDir = Join-Path $repoRoot '.local/toeic/ets2026/staging-bundle'

Push-Location $bundleDir
try {
    & $pythonExe "$repoRoot/scripts/toeic/import_ets2026.py" `
        --staging-origin https://staging.masterenglish-web.pages.dev `
        --base-dir . --accounts-env $accountsFile --tests 1
} finally {
    Pop-Location
}
```

File credential dùng `ADMIN_EMAIL`, `ADMIN_PASSWORD`; nếu cần người duyệt riêng,
đặt `ETS_REVIEWER_EMAIL`/`ETS_REVIEWER_PASSWORD` qua môi trường tiến trình. Nhập và
nghiệm thu Test 01 trước, sau đó áp dụng Tests 02–10. Dừng ở lỗi dry-run/quyền/quota;
không tự bỏ qua validation hoặc ghi đè bộ đã publish.

Importer bỏ qua bộ cùng tiêu đề đã PUBLISHED. Muốn thay nội dung bộ cũ, tạo
revision mới qua CMS rồi validate/submit/approve/publish; không dùng lặp lại lệnh
import để giả định rằng dữ liệu published đã được cập nhật.

## Nghiệm thu learner và hoàn tất

Thêm `LEARNER_EMAIL`/`LEARNER_PASSWORD` vào file cấu hình ngoài Git, chạy trong
thư mục gói dữ liệu:

```powershell
& $pythonExe "$repoRoot/scripts/toeic/verify_ets2026.py" `
    --staging-origin https://staging.masterenglish-web.pages.dev `
    --base-dir . --accounts-env $accountsFile --tests 1 2 3 4 5 6 7 8 9 10 `
    --output verify-staging.json
```

Verifier không tự đóng các lượt làm có sẵn. Nó tạo lượt thử riêng, kiểm tra
idempotency/autosave/chấm điểm, ẩn lời giải trước nộp, đủ 200 câu kết quả và
23 nhóm transcript LC; media phải đáp ứng Range/CORS. Khi có lỗi giữa chừng,
kiểm tra lượt thử của tài khoản nghiệm thu, không đóng lượt của người khác.

Kiểm tra CORS bằng HTTP và kiểm tra phát media trên UI là hai bằng chứng khác
nhau. FE hiện dùng `<img>`/`<audio>` gốc, không bật `crossOrigin`; browser có thể
tải/phát media dù response không có `Access-Control-Allow-Origin`. Khi verifier
báo CORS, phải kiểm tra browser để phân biệt lỗi phát thực tế với yêu cầu CORS
của phép đo; không tự kết luận media đã hỏng, cũng không ghi kết quả CORS là pass.

Sau khi đủ 10 đề được publish, kiểm tra thêm trên UI staging ở laptop/mobile,
đưa hạn mức upload về mặc định và ghi checksum gói, kết quả nghiệm thu, commit
backend/frontend đang deploy. Người dùng cần bắt đầu lượt mới để lấy snapshot
nội dung mới. Cấu hình 120 phút hiện không đồng nghĩa đã có EXAM tự nộp theo giờ.
