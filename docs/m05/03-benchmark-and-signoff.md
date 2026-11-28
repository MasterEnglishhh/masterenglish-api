# M05 — Benchmark và sign-off

**Trạng thái: KHÔNG ĐẠT (sign-off latency).** Chạy cục bộ trên Docker Desktop Windows, ngày 2026-11-27/28. Chức năng, số câu lệnh SQL, nén gzip và trần tài nguyên đều đạt. Bốn ngưỡng độ trễ p95 của k6 bị vượt (`catalog`, `get_full`, `results`, `start_full`). Theo T7 O3, bản này chưa được sign-off và cần mở việc tối ưu.

## 1. Môi trường

| Mục | Giá trị |
|---|---|
| API | nhánh `feat/m05-toeic`, HEAD `af83b55cb9aa369d5e248bd201b373d89c665f01`, kèm merge chưa commit từ `origin/main` `cfacf8c1c064777d8fc01e54abe34ab164226de0` và các sửa đổi M05 trong working tree |
| Web | `masterenglish-web` HEAD `616e21748cb90dceae866b5c19c6a9a9a52b4bfd` (build từ source, O1) |
| Máy chủ | Windows 11 Home 10.0.26300, Intel i5-12450H (8 nhân, 12 luồng), 15,73 GB RAM, Docker Server 29.9.3 linux/amd64 |
| Loại chạy | compose cục bộ (O5), không phải EC2 `t3.small` thật |
| Image | `postgres:17`, `eclipse-temurin:21-jre-noble`, `node:24-bookworm-slim`, `grafana/k6:1.0.0` |
| Postgres | 0,5 CPU, 384 MiB, `shared_buffers=64MB`, `max_connections=30`, `work_mem=4MB`, `effective_cache_size=192MB`, `pg_stat_statements` |
| API | 1,0 CPU, 768 MiB, `-XX:MaxRAMPercentage=60.0 -XX:+ExitOnOutOfMemoryError`, Hikari `max=5`, `connection-timeout=30000` |
| Web | 0,5 CPU, 384 MiB, `--max-old-space-size=256` |

Compose benchmark không mô phỏng được cơ chế CPU credit của `t3.small`.

## 2. Round-trip SQL

### 2.1. Trong test (`RoundTripBudgetTests`, đếm theo thread HTTP)

| Ca | Đo được | Ngân sách |
|---|---:|---:|
| startFullTest | 15 | 15 |
| getFullTest | 5 | 5 |
| autosave | 4 | 4 |
| autosaveReplay | 2 | 2 |
| submitFullTest | 4 | 4 |
| listener async sau submit | 3 | 3 |
| submitAgain | 3 | 3 |
| results | 5 | 5 |
| startPart5Set | 11 | 15 |

### 2.2. Trên stack thật (`pg_stat_statements`, trung vị 3 lần, file `build/benchmark/roundtrips.json`)

Nền xác thực (`GET /api/v1/users/me`) là 3 câu lệnh.

| Request | Đo được | Trừ nền | Ngân sách |
|---|---:|---:|---:|
| POST /attempts Full Test | 17 | 14 | 15 |
| GET /attempts/{id} | 7 | 4 | 5 |
| PUT /answers | 6 | 3 | 4 |
| POST /submit | 6 | 3 | 4 |
| Listener async | 3 | — | 3 |
| GET /results | 7 | 4 | 5 |

Ước lượng ban đầu của T0 là khoảng 25 câu lệnh cho `start`. Thực tế còn 14 sau khi trừ nền.

Body `GET` Full Test: 171.196 byte chưa nén, 37.541 byte gzip trên đường truyền (`Content-Encoding: gzip`).

## 3. k6 (`burst` 10 VU + `steady` 15 VU, 5 phút)

3.380 request, 0,00% lỗi HTTP. Checks: `no_5xx` 3330/3330, `expected_status` 3330/3330, `gzip_full` 160/160. `PUT` 409 `VERSION_CONFLICT`: 0.

| Tag | n | min (ms) | p50 | p95 | p99 | max | Ngưỡng p95 | Kết quả |
|---|---:|---:|---:|---:|---:|---:|---|---|
| catalog | 10 | 89,2 | 196,3 | 298,9 | 298,9 | 298,9 | < 200 | KHÔNG ĐẠT |
| start_full | 85 | 85,0 | 909,9 | 3.025,4 | 3.989,8 | 3.989,8 | < 800 | KHÔNG ĐẠT |
| get_full | 85 | 21,6 | 388,2 | 2.177,5 | 2.592,7 | 2.592,7 | < 200 | KHÔNG ĐẠT |
| results | 75 | 22,9 | 93,9 | 783,6 | 1.022,8 | 1.022,8 | < 200 | KHÔNG ĐẠT |
| submit | 75 | 13,6 | 41,5 | 517,5 | 726,6 | 726,6 | < 500 | KHÔNG ĐẠT (k6 báo 499,5 ms ở summary, 517,5 ms khi tính lại từ raw) |
| autosave (tham khảo) | 3000 | 7,9 | 19,4 | 52,8 | 484,2 | 1.200,1 | — | — |

Ghi chú: cột p95 lấy từ `k6-raw.json` của lần chạy cuối; k6 summary tính p95 hơi khác (ví dụ `start_full` 3.023 ms, `get_full` 2.166 ms, `results` 725 ms).

Quan sát: độ trễ cao tập trung ở các request đồng pha (10 VU `burst` ở t=0 và 15 VU `steady` ở t=60 s cùng gọi `start_full` rồi `get_full`). Các vòng sau khi VU đã lệch pha cho kết quả thấp hơn nhiều (`submit` 13,6–54 ms, `results` 22,9–47 ms). API đạt CPU tối đa 99,46% (giới hạn 1,0 CPU) và Hikari có tối đa 8 luồng chờ. Đây là giả thuyết về nghẽn CPU và pool, chưa được kiểm chứng bằng profiler.

Dữ liệu thô: `build/benchmark/k6-summary.json`, `k6-raw.json` (không đưa vào repo; `setup_data` trong summary chứa token phiên).

## 4. Tài nguyên

| Container | RAM đỉnh | % trần | CPU đỉnh | OOMKilled |
|---|---:|---:|---:|---|
| postgres | 139,1 MiB | 36,22% | 53,49% | false |
| api | 644,6 MiB | 83,93% | 99,46% | false |
| web | 55,8 MiB | 14,54% | 5,39% | false |

Heap API đỉnh 268,14 MiB (≤ 460 MiB). GC pause: 49 lần, tổng 1,366 s, tối đa 22 ms. Hikari: `max=5`, `active` tối đa 5, `pending` tối đa 8, `timeout=0`. `SHOW shared_buffers` = 64MB. Log Postgres không có `FATAL` hay `out of memory`.

## 5. SLA chốt (ADR-13)

Chưa chốt. `start_full` p95 đo được khoảng 3.025 ms, vượt trần 800 ms của O3. Các số đo trên chỉ có giá trị tham khảo cho môi trường Docker Desktop.

## 6. Security audit

| # | Hạng mục | Kết quả | Bằng chứng |
|---|---|---|---|
| S-01 | IDOR | Đạt | `SecurityAndOwnershipTests` (xanh trong lần chạy 51/51) |
| S-02 | CSRF | Đạt | `SecurityAndOwnershipTests`; smoke k6 xác nhận ghi cần đúng token |
| S-03 | Lộ đáp án trước nộp | Đạt | `DeepAntiLeakTests` |
| S-04 | XSS frontend | Chưa kiểm | Thuộc T6, ngoài repo API |
| S-05 | SQL injection | Đạt | `git grep` cho `createNativeQuery(.*+` và `@Query(.*+ *[a-z]` trong `src/main/java`: 0 kết quả |
| S-06 | Idempotency key | Đạt | `IdempotencyAndCasTests.missingOrBadIdempotencyKey400` |
| S-07 | Media URL | Đạt | TTL ký 5 phút (`R2PronunciationStorage`); `git grep` `log.*(signed|presign)`: 0 kết quả |
| S-08 | ProblemDetail không lộ nội bộ | Đạt | `SecurityAndOwnershipTests` kiểm không có stack trace |
| S-09 | Payload event | Đạt | `MistakeRecordEventIntegrationTests.serializedEventHasNoContent` có trong repo |
| S-10 | Secret | Đạt | `compose.benchmark.yaml` chỉ tham chiếu `${VAR}`; `.env.benchmark` bị gitignore; chỉ `.env.benchmark.example` được theo dõi |
| S-11 | Giới hạn lạm dụng | Phát hiện mức Thấp | Autosave và start không có rate limit riêng, chỉ có trần 5 lượt mở và CAS |
| S-12 | Phụ thuộc | Ghi nhận | Spring Boot 4.1.2, Spring Modulith 2.1.1, Next 16.4.6, React 19.3.0 |

## 7. Ma trận DoD

Chỉ liệt kê những gì đã chạy trong phiên này.

- Đã chạy và đạt: 51 test (`ArchitectureTests`, `LayerArchitectureTests`, `com.masterenglish.api.m05.*`), gồm `MigrationImmutabilityTests`, `M05UpgradeFromV13Tests`, `RoundTripBudgetTests`, `DeepAntiLeakTests`, `IdempotencyAndCasTests`, `SubmitConcurrencyAndListenerTests`, `SecurityAndOwnershipTests`, `UnifiedEngineRegressionTests`, `TableOwnershipTests`, `CrossModuleRelationTests`, `PracticeEventsSurfaceTests`.
- C-01 (JSON trong docs): mọi khối ```json trong `docs/m05/**` đều parse được (02: 21 khối; T0: 28; T1: 6; T2: 3; T3: 4; T4: 7; T5: 1; 0 lỗi).
- Chưa kiểm hoặc ngoài phạm vi: toàn bộ T6 (frontend, `e2e/practice-real.spec.ts`, 4 ca web mới), T0-6 (bản ghi duyệt S1–S12 là việc thủ công), T1-9 (Q7 production), T2-8 (206 trên R2), sign-off trên EC2 thật.

## 8. Giới hạn và rủi ro còn lại

- Docker Desktop trên Windows (WSL2) khác EC2 về I/O và cơ chế giới hạn CPU; không có mô phỏng CPU credit.
- R2 chưa đo (`R2_ENABLED=false`); `/media` không được gọi trong benchmark.
- Kịch bản k6 cho 10–15 VU bắt đầu đồng pha, nặng hơn mức người dùng thực.
- Frontend T6 chưa được kiểm trong lần này.

## 9. Sign-off

| Tiêu chí | Kết quả |
|---|---|
| Ngưỡng k6 xanh | KHÔNG ĐẠT |
| `hikaricp.connections.timeout` = 0 | Đạt |
| RAM đỉnh dưới `mem_limit`, không OOM | Đạt |
| Heap đỉnh ≤ 460 MiB | Đạt (268,14 MiB) |
| Postgres không `FATAL`/`out of memory` | Đạt |
| `PUT` 409 `VERSION_CONFLICT` = 0 | Đạt |
| Nén gzip (AD-3) | Đạt |

**Kết luận: chưa sign-off.** Việc cần làm: tìm nguyên nhân độ trễ của `start_full`, `get_full`, `catalog`, `results` khi đồng pha, rồi chạy lại trên EC2 `t3.small` thật (O5).
