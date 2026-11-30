# M06 — Bằng chứng nghiệm thu

Ngày nghiệm thu ban đầu: 30/11/2026. Nhánh `feat/m06-results`, baseline ban đầu `8283408075950b90eefd7d3255995e83f03b86e6`. Backend M06.01–.09 và API contract đã triển khai và review; xem kết quả kiểm tra trên baseline mới nhất bên dưới. Chưa merge/phát hành.

## Kiểm tra trước khi đẩy nhánh — 01/12/2026

- Baseline `599ea0883c72918d653cb78a0f5cea2490d4d086` cộng toàn bộ M06 local. Không sửa code sản phẩm giữa hai lượt kiểm tra.
- JDK 21.0.13, Docker 29.10.1, PostgreSQL 17 qua Testcontainers. Lệnh `.\gradlew.bat spotlessCheck check bootJar --max-workers=1 --no-daemon` kết thúc **exit 1 sau 29m59s**: 184 lớp, 1.156 test; 1.103 pass, 46 fail, 7 skip nền tại `ProposedDatabaseSchemaTests`.
- Nguyên nhân gốc của 46 lỗi: PostgreSQL container không hoàn tất startup trong thời hạn chờ log `database system is ready to accept connections`; Spring context dùng chung không khởi tạo được. Đây là lỗi khởi tạo trước khi chạy kiểm tra nghiệp vụ, không phải assertion nghiệp vụ thất bại.
- Chạy lại riêng toàn bộ 13 lớp bị ảnh hưởng bằng `spotlessCheck test --tests '<tên lớp>' ... bootJar --max-workers=1 --no-daemon`: **exit 0 sau 4m08s**, 14 lớp gồm một lớp nested, **49/49 test pass**, 0 fail/error/skip. Đối chiếu XML theo classname và tên test xác nhận toàn bộ 46 test lỗi ở lượt đầu đã thực sự chạy lại và pass, không thay code/config hoặc nới timeout.
- Các lớp chạy lại: `AttemptAccessTests`, `AttemptGetTests`, `AttemptHistoryTests`, `AttemptStartTests`, `AutosaveConcurrencyTests`, `MaterialBodyContractTests`, `MediaRedirectTests`, `PreSubmitLeakTests`, `ResultFieldNamingTests`, `StatisticsTests`, `SubmitConcurrencyTests`, `GradingEngineIntegrationTests`, `StartConcurrencyTests`.
- Python pronunciation **2/2 pass**; `git diff --check` đạt. `spotlessCheck` và `bootJar` thành công từ output đã lưu trong cache Gradle (`UP-TO-DATE`); task `test` thực sự chạy ở cả hai lượt.
- **Không tính full gate trên baseline mới là PASS**: chưa chạy lại toàn suite sau lỗi startup. Chưa merge, chạy migration trên DB chung hoặc deploy. Quy trình cutover V31/V32 ở phần giới hạn phát hành vẫn áp dụng.

## Đồng bộ main sau review — 30/11/2026

- Nhánh đã fast-forward lên `origin/main` tại `599ea0883c72918d653cb78a0f5cea2490d4d086` (PR24/25), rồi áp lại toàn bộ M06 chưa commit. Không có xung đột;82 file ngoài ba file Results giao nhau được đối chiếu blob Git và giữ nguyên nội dung.
- Đã nhận cập nhật M04 Grammar, fix `85a77ed` về replay hash V13 và `3e48136` về ABANDONED sau7 ngày. Ba file Results được ghép tự động vẫn giữ source MISTAKES, canonical hash và liên kết Learning trong transaction.
- Kiểm tra sau đồng bộ: **104/104 test pass**,12 lớp,0 lỗi/skip; `spotlessCheck` và `bootJar` pass,4m06s. Gồm các ca `v13StoredHashStillReplays`, `autosaveAfterSevenIdleDaysAbandonsAndCommits`, `submitAfterSevenIdleDaysAbandonsWithoutScore`, API/concurrency M06 và hồi quy Grammar/tiến độ học.
- Lượt full1.146 test và Python2/2 ở phần dưới chạy trên baseline8283408 trước đồng bộ; chưa chạy lại toàn suite trên599ea08. Không dùng kết quả cũ để khẳng định full suite của tổ hợp mới đã pass.

Lệnh sau đồng bộ (JDK21, Docker/PostgreSQL17):

```powershell
.\gradlew.bat spotlessCheck test `
  --tests '*AttemptStartTests' --tests '*AutosaveTests' `
  --tests '*AttemptServiceImplTests' --tests '*AttemptHistoryUnitTests' `
  --tests '*RequestHasherTests' --tests '*M06MistakeApiTests' `
  --tests '*GrammarControllerIntegrationTests' `
  --tests '*LessonProgressControllerIntegrationTests' `
  --tests '*ArchitectureTests' --tests '*LearningSqlBoundaryTests' `
  --tests '*RoundTripBudgetTests' bootJar --no-daemon
```

## Môi trường và lệnh

- Windows, Temurin 21.0.13, Gradle Wrapper, Docker Desktop 29.9.3, PostgreSQL 17 qua Testcontainers. Dùng secret giả do task `test` cấp.
- Docker ban đầu chưa chạy; đã khởi động Docker Desktop và xác nhận `docker info` trước integration tests.
- `gradlew.bat spotlessApply test --tests '*M06*' --tests '*AttemptHistoryTests' --tests '*RoundTripBudgetTests' --no-daemon`: **pass**, 2m59s. Chạy riêng vòng tiếp theo cho các ca biên bổ sung.
- `gradlew.bat test --tests '*MistakeRecord*Tests' --tests '*MistakeProjectionTests' --tests '*ResultsQueryWindowTests' --tests '*ArchitectureTests' --tests '*LayerArchitectureTests' --tests '*LearningSqlBoundaryTests' ... --no-daemon`: các lớp này pass; vòng đầu phát hiện budget listener M05 cũ cần cập nhật có giải thích dưới đây.
- `.\gradlew.bat spotlessCheck check bootJar --no-daemon`: **PASS**,18m06s.184 lớp,1.146 test:1.139 pass,0 failure/error,7 skipped vốn có ở `ProposedDatabaseSchemaTests` (thiết kế cũ, không phải test runtime M06). `bootJar` tạo `build/libs/app.jar`.
- `python -B -m unittest discover -s scripts/pronunciation -p 'test_*.py' -v`: **PASS**,2/2.
- `git diff --check`: **PASS**. Các migration đã có V1–V30 không bị sửa; không thêm dependency.

Lượt full đầu bị lỗi PostgreSQL startup timeout và lan sang các lớp dùng chung context; đã dừng để sửa assertion migration media còn cố định V30/13 migration thành V32/15, rồi chạy lại. Không thay/nới điều kiện startup hay bỏ test. Python pronunciation: **2/2 pass**. Vòng `review-green2`: toàn bộ `M06MistakeApiTests` và `M06UpgradeTests` **pass**, 1m04s.

Lượt full tiếp theo từng ghi nhận3 fixture/expectation chưa cập nhật: danh sách ErrorCode, danh sách facade PracticeEvents và fixture câu trả lời đúng nhưng lại kỳ vọng mistake. Đã sửa đúng kỳ vọng mới, chạy lại các lớp liên quan và chạy lại full sạch thành công như trên. Ca mở rộng đúng200câu pass với18SQL trong cả lượt riêng và full cuối.

## Review độc lập

Reviewer đọc toàn bộ diff và file mới, tìm thấy 3 Important, không Critical. Đã sửa cả ba và reviewer đối chiếu lại đúng các bản sửa:

1. Loại câu đã rời nhóm khỏi MISTAKES trước khi dựng raw unit; GET/POST giữ nhóm hiện hành hợp lệ, từ chối chọn trực tiếp câu đã rời nhóm. Test thay câu ở cùng `group_position`.
2. Đọc/khóa các `question_types` thực tế sau khi khóa câu hỏi; không dùng cờ enabled đọc trước khóa. Test disable type commit ở transaction riêng giữa discovery và seal, kỳ vọng409/no attempt.
3. Resolve timezone trước transaction đọc report/history. Test lỗi PostgreSQL thật `division by zero` trong preference lookup vẫn trả200 với fallback, tránh transaction đã aborted.

Các test atomic link failure và concurrent same-key cũng pass. Bản sửa type thêm một query batch cho mỗi page/start; bảng dưới là số đo sau sửa.

## Dataset và budget thực đo

`M06ReportBudgetTests` tạo một bài Full Test thật, chấm 100 đúng/100 bỏ trống, clone thành 500 bài SUBMITTED ×200 snapshot =100.000 quan sát của cùng user, đủ 7 Part. Snapshot clone có topic đa nhãn; ID snapshot/option/group và answer key đều remap; không sửa dữ liệu gốc hay dùng ngân hàng live để tính báo cáo. Thời gian chỉ mô tả một lần chạy local, không phải SLO hoặc benchmark production.

| Thao tác | SQL thực đo | Trần | Elapsed local (ms) |
| --- | ---: | ---: | ---: |
| Projection trên lịch sử 100k, 200 question IDs | 4 | 7 gồm history | 2398 |
| Overview | 2 | 4 | 899 |
| Parts | 2 | 4 | 857 |
| Trends | 3 | 4 | 228 |
| History | 3 | 3 | 21 |
| Mistakes size20 | 7 | 8 | 30 |
| Mistakes size100 | 7 | 8 | 29 |
| Start MISTAKES 100 selected IDs | 16 | 20 | 207 |
| Start MISTAKES 100 selected IDs →200 câu (fixture riêng) | 18 | 20 | 244 |

`EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` dùng chính CTE facts/counts với owner/category predicates trên dataset100k: root `Aggregate`, execution179.881ms, shared-hit blocks415423. Không bỏ owner/submitted predicates để tạo kết quả đo. Full test kiểm totals100.000, correct50.000, wrongCount500 ở100 mistake records và budget không tăng theo page size.

Số query trên không tính auth/refresh, bao gồm lookup timezone khi áp dụng; recorder theo thread bỏ truy vấn async khỏi HTTP budget. Listener async thực đo 6 statement gồm hai statement registry, user lock, guard, batch history và batch upsert. Budget cũ 3 statement chỉ đủ listener OPEN-only; cập nhật duy nhất gate listener lên7 (≤6 ngoài history), giữ nguyên mọi gate HTTP M05.

## Ma trận nghiệm thu

| Gate | Bằng chứng tự động |
| --- | --- |
| A01 | `AttemptHistoryTests`, `AttemptHistoryUnitTests`: owner, filters, Part/topic, range, pagination và ngày hết giờ. |
| A02 | Bộ M05 hiện có về submit/results, private leak, snapshot freeze và media/revoke; chạy lại trong full suite. |
| A03 | `AttemptHistoryTests`, `StatisticsTests`, `ResultsTrendTests`: 7 Part, counts thật, sample19/20, HALF_UP, empty/null. |
| A04 | `AttemptHistoryTests`: frozen tags A/B, allocation/multi_label, sửa live tag, vocabulary unclassified. |
| A05 | `ResultsQueryWindowTests`, `ResultsTrendTests`, `AttemptHistoryTests`: DST23/25, leap366, tuần cắt, weighted counts, kỳ trước rỗng và TIME_LIMIT muộn. |
| A06 | `MistakeRecordEventIntegrationTests`, `MistakeRecordConcurrencyTests`, `SubmitConcurrencyAndListenerTests`: guard, replay/retry, all-correct và overlapping events. |
| A07 | `M06MistakeApiTests`, migration tests: owner/IDOR, role, input, preview, revoked source và FK ownership. |
| A08 | `M06MistakeApiTests`, `MistakeSealLimitTests`, `M06ReportBudgetTests`: canonical replay, resolved source, whole-group/dedupe, 100 selected IDs mở rộng đúng200câu pass;201 reject trước ghi. |
| A09 | `MistakeProjectionTests`, event/concurrency tests và `M06MistakeApiTests`: lifecycle/reopen, out-of-order/equal-time UUID, correct từ MISTAKES. |
| A10 | `M06UpgradeTests`: V13→V30→M06, giữ IDs/hash/snapshot, guard; backfill correct history và rollback dữ liệu legacy không đối soát được. |
| A11 | `ArchitectureTests`, `LayerArchitectureTests`, `LearningSqlBoundaryTests`. |
| A12 | Full gate184 lớp/1.146 test,0 lỗi; Python2/2; review độc lập và ba bản sửa đã xác nhận. Query budgets, dataset100k và EXPLAIN ở trên. |

## Giới hạn phát hành

- Không có code frontend trong phạm vi này; frontend dùng [API contract](01-api-contract.md).
- Không tự chạy migration trên DB dùng chung. Release phải dừng/drain node dùng listener OPEN-only trước V31/V32 rồi khởi động bản mới; không rolling đồng thời hai listener.
- Sổ lỗi cập nhật async sau submit; báo cáo đọc dữ liệu SUBMITTED trực tiếp. Không cam kết sổ lỗi đồng bộ trong response submit.
- Chưa chạy load test production; sign-off latency M05 tồn tại trước M06 không được coi là đã giải quyết bằng các số local ở trên.
