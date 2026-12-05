# Vocabulary Enrichment Runbook (`vi_en_500_v1`)

Quy trình bổ sung phát âm chuẩn Anh-Anh (`en-GB`, Piper `en_GB-cori-high`), phiên âm IPA, và nghĩa giải thích tiếng Anh (`definition_en`) cho namespace `vi_en_500_v1` theo cơ chế revision bất biến (giữ nguyên `word.id`, `word_senses.id`, `meaning_vi`, ví dụ, tiến độ học SRS của người học và deck đã ghim revision cũ).

---

## 1. Phân tách môi trường R2 & Database

| Môi trường | Database | Object Storage (R2 / MinIO) | Ghi chú an toàn |
|---|---|---|---|
| **Local (Dev / Thử nghiệm)** | `masterenglish` (hoặc `masterenglish_vocab_test` khi test script) | Docker MinIO `http://127.0.0.1:19000`, bucket `masterenglish-media-dev` | Profile `local` chặn ghi vào bucket chứa `production`, `prod`, hoặc `backup`. |
| **Staging** | Staging PostgreSQL | Bucket R2 Staging riêng | Chạy `dry-run` -> kiểm tra 0 issues -> backup DB -> chạy `apply`. |
| **Production** | Production PostgreSQL | `masterenglish-media-production` | Chỉ chạy sau khi Staging xác nhận phát âm & giao diện chuẩn. |

---

## 2. Xuất danh sách từ vựng từ Staging (`vi_en_500_v1`)

Chạy truy vấn chỉ-đọc tại [`scripts/content/export_vocab_namespace.sql`](../../scripts/content/export_vocab_namespace.sql) trên database **Staging** (truy vấn chỉ lấy nội dung đã xuất bản, không đụng bảng người dùng hay secrets):

- **Bằng pgAdmin**: mở Query Tool trên DB Staging -> chạy toàn bộ SQL trong `scripts/content/export_vocab_namespace.sql` -> copy giá trị cột `export_json` lưu thành file `build/vocab-enrich/vi_en_500_export.json`.
- **Bằng `psql`**:
  ```bash
  psql -X -U <DB_USER> -d <DB_NAME> -At -f masterenglish-api/scripts/content/export_vocab_namespace.sql > build/vocab-enrich/vi_en_500_export.json
  ```

---

## 3. Tạo dữ liệu làm giàu (`ipa`, `definitionEn`, `ttsText`) & sinh MP3 Piper

1. Chuẩn bị file đầu vào `input.json` (từ `vi_en_500_export.json`) với cấu trúc cho từng mục:
   - Giữ nguyên `externalKey` và `lemma`.
   - Bổ sung `ipa` (chuẩn Anh-Anh `/.../`), tùy chọn `ttsText` nếu cần nhấn đúng trọng âm theo loại từ (ví dụ danh từ `record` vs động từ `record`), và `senses[]` với `senseNo` (hoặc `partOfSpeech` + `meaningVi`) kèm `definitionEn` tiếng Anh rõ ràng, tự nhiên.
   - Không ghi đè hay xóa `meaningVi` và các câu ví dụ hiện có.
2. Chạy script Docker Piper + FFmpeg để sinh hàng loạt file `.mp3` (`64kbps`, `22050Hz`, mono, loudness normalized `-16 LUFS`) và `manifest.json` (`masterenglish-vocab-enrich-v1`):
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\masterenglish-api\scripts\pronunciation\prepare_enrichment.ps1 `
     -InputJson .\masterenglish-api\build\vocab-enrich\vi_en_500_enriched_input.json `
     -OutputDir .\masterenglish-api\build\vocab-enrich\vi_en_500
   ```
   *(Model Piper `en_GB-cori-high.onnx` được cache sẵn tại `build/pronunciations/model`, không cần tải lại cho các lần chạy sau.)*

---

## 4. Kiểm tra (`dry-run`) và áp dụng (`apply`) bằng `--vocab-enrich`

### 4.1. Thử nghiệm Local (DB tách riêng `masterenglish_vocab_test` + MinIO `127.0.0.1:19000`)

1. Khởi động Postgres & MinIO local (`masterenglish-media-dev`):
   ```powershell
   docker compose -f .\masterenglish-infra\compose.local.yaml up -d postgres minio
   ```
2. Build JAR và chạy `dry-run`:
   ```powershell
   .\masterenglish-api\gradlew.bat -p masterenglish-api bootJar --no-daemon
   java "-Duser.timezone=UTC" -jar .\masterenglish-api\build\libs\app.jar `
     --spring.profiles.active=local `
     --spring.datasource.url=jdbc:postgresql://127.0.0.1:15432/masterenglish_vocab_test `
     --vocab-enrich `
     --app.vocabulary.enrich.mode=dry-run `
     --app.vocabulary.enrich.manifest=masterenglish-api/build/vocab-enrich/sample-10/manifest.json
   ```
   Kiểm tra dòng log kết quả:
   `VOCAB_ENRICH_OK mode=dry-run db=masterenglish_vocab_test bucket=masterenglish-media-dev namespace=vi_en_500_v1 ... issues=0`
3. Chạy `apply` (lưu báo cáo đối chiếu `report-out` để audit/rollback):
   ```powershell
   java "-Duser.timezone=UTC" -jar .\masterenglish-api\build\libs\app.jar `
     --spring.profiles.active=local `
     --spring.datasource.url=jdbc:postgresql://127.0.0.1:15432/masterenglish_vocab_test `
     --vocab-enrich `
     --app.vocabulary.enrich.mode=apply `
     --app.vocabulary.enrich.manifest=masterenglish-api/build/vocab-enrich/sample-10/manifest.json `
     --app.vocabulary.enrich.actor-email=<CONTENT_ADMIN_EMAIL> `
     --app.vocabulary.enrich.reviewer-email=<REVIEWER_ADMIN_EMAIL> `
     --app.vocabulary.enrich.report-out=masterenglish-api/build/vocab-enrich/sample-10-report.json
   ```
4. Chạy lại `dry-run` ngay sau `apply`: xác nhận `action=0`, `complete=<tổng số từ>`, `issues=0` (tính idempotent).

### 4.2. Chạy trên Staging và Production

> [!IMPORTANT]
> Trước khi chạy `apply` trên Staging hoặc Production, **bắt buộc**:
> 1. Chạy `dry-run` trên chính môi trường đó và kiểm tra `issues=0` (không có `MISSING_KEY`, `DRAFT_CONFLICT`, `INVALID_AUDIO`, `UNPUBLISHED`).
> 2. Tạo bản backup database (`pg_dump` snapshot) trước thời điểm chạy `apply`.
> 3. Không mount nhầm `.env` local hoặc chạy với `--spring.profiles.active=local`.

Chạy qua container một lần (`--no-deps`) gắn bundle thư mục `manifest.json` + `.mp3` (chỉ đọc):

1. **`dry-run` trước khi ghi**:
   ```bash
   docker compose run --rm --no-deps \
     -v /path/to/vi_en_500:/opt/vocab-enrich:ro \
     api \
     --vocab-enrich \
     --app.vocabulary.enrich.mode=dry-run \
     --app.vocabulary.enrich.manifest=/opt/vocab-enrich/manifest.json \
     --app.vocabulary.enrich.report-out=/tmp/vocab-enrich-dryrun.json
   ```
2. **`apply` (cùng ngày backup DB)**:
   ```bash
   docker compose run --rm --no-deps \
     -v /path/to/vi_en_500:/opt/vocab-enrich:ro \
     -v /path/to/reports:/opt/vocab-reports \
     api \
     --vocab-enrich \
     --app.vocabulary.enrich.mode=apply \
     --app.vocabulary.enrich.manifest=/opt/vocab-enrich/manifest.json \
     --app.vocabulary.enrich.actor-email=<CONTENT_ADMIN_EMAIL> \
     --app.vocabulary.enrich.reviewer-email=<REVIEWER_ADMIN_EMAIL> \
     --app.vocabulary.enrich.report-out=/opt/vocab-reports/vi_en_500-apply-report.json
   ```
   *(Lưu ý: đặt `actor-email` là tài khoản `CONTENT_ADMIN`; nếu hệ thống bật duyệt 2 người hoặc không tự duyệt, truyền thêm `reviewer-email` là một tài khoản `CONTENT_ADMIN` khác.)*

---

## 5. Kiểm tra sau khi áp dụng & Rollback

1. **Xác minh trên DB & Domain phát âm**:
   - Kiểm tra 10–20 từ mẫu (đặc biệt các từ đa nghĩa / lệch trọng âm như `account`, `record`, `present`, `project`, `book`) trên web/API `GET /api/v1/vocabulary/words/{id}` và `GET /api/v1/vocabulary/pronunciations/{revisionId}/ticket`.
   - Kiểm tra `action=0`, `issues=0` khi chạy lại `dry-run`.
2. **Rollback an toàn nếu cần**:
   - File `report-out` (`*-apply-report.json`) lưu đầy đủ `previousRevisionId` và `newRevisionId` cho từng `externalKey`.
   - Không sửa hay xóa trực tiếp R2 object hoặc dòng đã publish; sử dụng quy trình content authoring để mở draft mới khôi phục từ snapshot của `previousRevisionId` rồi publish, hoặc khôi phục từ bản backup DB đã chụp trước `apply`.
