# M05 Benchmark Optimization & PR Readiness Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Tối ưu hiệu năng 5 endpoint M5 đạt toàn bộ ngưỡng p95 trên cấu hình mô phỏng `t3.small`, chốt sạch trạng thái Git và kiểm định CI (`spotlessCheck`, `check`, `bootJar`, `docker build .`) để nhánh `feat/m05-toeic` sẵn sàng mở PR merge vào `main`.

**Architecture:** Giữ nguyên kiến trúc Spring Modulith (`practice` chọn/khóa/kiểm toàn vẹn nguồn đề, `results` sở hữu snapshot bất biến và chấm điểm, `learning` nhận `ResultsEvents` bất đồng bộ). Tập trung bỏ nút thắt ở 3 lớp đã quan sát được trong code: (1) bỏ đánh giá `LEFT JOIN LATERAL` hai lần trong `PracticeSetRepository.findCatalogPage`, (2) thu hẹp `TransactionTemplate` chỉ bọc SQL reads/writes để nhả kết nối Hikari (`max=5`) trước khi map/serialize 242 JSON snapshots và bỏ `ObjectMapper.convertValue` + Postgres `jsonb -` ở `get_full`/`results`, (3) giảm parse JSON lặp lại trong `QuestionSelectionServiceImpl.prepareSeal` bằng cache theo revision bất biến kết hợp kiểm tra visibility live từ DB.

**Tech Stack:** Java 21, Spring Boot 4.1.2, Spring Modulith 2.1.1, PostgreSQL 17, Jackson, HikariCP, Docker Compose + Grafana k6 (`scripts/benchmark/m05.js`), Gradle Wrapper.

**Spec:**
- `docs/m05/03-benchmark-and-signoff.md`
- `docs/m05/tasks/T7-brief-verification-security-and-benchmark.md`
- `docs/practice/CONTRACT.md`

## Global Constraints

- Ngưỡng p95 k6 bắt buộc (`scripts/benchmark/m05.js`): `catalog < 200 ms`, `start_full < 800 ms`, `get_full < 200 ms`, `results < 200 ms`, `submit < 500 ms`; `no_5xx = 100%`, `expected_status = 100%`, `gzip_full = 100%`, `VERSION_CONFLICT = 0`.
- Ngân sách câu lệnh SQL (`RoundTripBudgetTests`): `startFullTest <= 15`, `getFullTest <= 5`, `autosave <= 4`, `autosaveReplay <= 2`, `submitFullTest <= 4`, `listener <= 3`, `submitAgain <= 3`, `results <= 5`.
- Trần tài nguyên benchmark (`compose.benchmark.yaml`): Postgres `0.5 CPU / 384 MiB / max_connections=30 / shared_buffers=64MB`, API `1.0 CPU / 768 MiB`, `hikaricp.connections.timeout = 0`, `OOMKilled = false`.
- Bảo toàn tuyệt đối các ràng buộc bảo mật & kiến trúc: không phá `ArchitectureTests`, `LayerArchitectureTests`, `TableOwnershipTests`, `PreSubmitLeakTests`, `DeepAntiLeakTests`, `MaterialBodyContractTests`, `SnapshotImmutabilityTests`.
- Không sửa các migration đã merge `V1..V13`, `V16`, `V17`; giữ Hibernate `ddl-auto=validate`; mọi thay đổi code phải pass `.\gradlew.bat spotlessCheck check bootJar --no-daemon` và `docker build .`.

## Review Focus

- **Rò rỉ dữ liệu private khi bỏ `jsonb - 'meta' - 'legacy_backfill'`:** Khi `findPublicQuestions` trả nguyên `question_snapshot::text`, mapper tuyệt đối chỉ đọc và xuất đúng các field công khai (`question_kind`, `option_display`, `prompt`, `blank_key`, `insert_sentence`, `refs`, `materials`); kiểm chứng bằng `PreSubmitLeakTests` và `DeepAntiLeakTests`.
- **Dữ liệu cũ sau republish hoặc archive `ContentItem` khi cache `SealSource`:** Nếu cache theo `practiceSetId` mà không kèm `setRevisionId` hoặc bỏ qua `catalog_visible_items` / `published_revision_id` của từng câu hỏi/nhóm, lượt làm bài mới có thể dùng đề đã archive hoặc revision cũ; kiểm chứng bằng `RepublishRegressionTests` và `PrepareSealTests`.
- **Sai lệch JSON wire format khi bỏ `ObjectMapper.convertValue`:** `MaterialResponse.body` đổi từ `Map<String, Object>` sang `JsonNode` (hoặc cấu trúc tương đương) vẫn phải giữ chính xác key order / kiểu số / mảng / null giống snapshot gốc trong DB; kiểm chứng bằng `MaterialBodyContractTests`.
- **`Catalog` phân trang khi trang vượt quá số phần tử hoặc không có kết quả:** Nếu chuyển `findCatalogPage` sang dùng `count(*) OVER()`, tập rỗng trả `0` dòng khiến `totalElements` phải fallback về `0` (hoặc truy vấn nhẹ không lateral); kiểm chứng bằng `PracticeSetCatalogTests`.
- **Thu thập metric actuator sau khi khóa `/api/actuator/**` về `ROLE_SYSTEM_ADMIN`:** `scripts/benchmark/collect-metrics.ps1` mặc định dùng `bench-25@bench.invalid` (learner) sẽ bị `403`; phải cấu hình tài khoản có role `SYSTEM_ADMIN` cho script trước khi chạy benchmark.

---

### Task 1: Chốt mốc Git sạch & sửa `collect-metrics.ps1` + baseline profiling

**Files:**
- Modify: `scripts/benchmark/collect-metrics.ps1:1-76`
- Modify: `src/test/resources/db/m05-bench/m05_fulltest_seed.sql` (nếu cần gán role `SYSTEM_ADMIN` cho một user riêng dùng thu thập actuator, không dùng `bench-01..bench-25`)
- Read/Profile: `build/benchmark/` (output đo cục bộ, không track git)

**Interfaces:**
- Consumes: Nhánh `feat/m05-toeic` đã stage 7 file unmerged và có các bản vá Bước 1–2 đã pass `spotlessCheck check bootJar`.
- Produces: Lịch sử Git sạch không còn `.git/MERGE_HEAD`; số đo baseline chi tiết (SQL `EXPLAIN ANALYZE` + thời gian từng chặng Java) và `collect-metrics.ps1` lấy được metric sau khi khóa actuator.

- [ ] **Step 1: Xác nhận với người dùng và commit hoàn tất merge + bản vá Bước 1–2**

Kiểm tra danh sách file untracked (`??`) trong working tree để loại bỏ mọi file tạm nếu có, rồi commit hoàn tất merge `origin/main` và các sửa đổi Bước 1–2 theo quy ước `AGENTS.md` (chỉ chạy sau khi người dùng cho phép commit).
Run: `git status --short && git ls-files -u`
Expected: `git ls-files -u` rỗng, working tree sạch sau commit.

- [ ] **Step 2: Cập nhật tài khoản admin cho `scripts/benchmark/collect-metrics.ps1`**

Thêm user admin benchmark (ví dụ `bench-admin@bench.invalid` có role `SYSTEM_ADMIN`) vào `m05_fulltest_seed.sql` (chỉ seed test/benchmark, không chạm `V1..V23`), và đổi tham số `$Email` mặc định trong `scripts/benchmark/collect-metrics.ps1:4` sang tài khoản đó để `Get-Metric` không bị `403`.

- [ ] **Step 3: Chạy `EXPLAIN (ANALYZE, BUFFERS)` và đo timing nội bộ cho `catalog`, `start_full`, `get_full`, `results`**

Dựng stack `compose.benchmark.yaml` chạy thử ngắn hoặc chạy query trên Postgres seeded `m05_fulltest_seed.sql` để ghi nhận:
1. Execution plan + thời gian của `PracticeSetRepository.findCatalogPage` (query + countQuery).
2. Tỷ trọng thời gian trong `AttemptServiceImpl.doStart`: `prepareSeal` vs `SnapshotBuilder.build` vs 7 lệnh `insert*`.
3. Tỷ trọng thời gian trong `AttemptServiceImpl.get` / `results`: SQL R1–R5/Q1–Q5 vs `ActiveAttemptMapper`/`AttemptResultMapper` vs giữ Hikari connection.

---

### Task 2: Tối ưu `GET /api/v1/practice-sets` (`catalog`) xuống dưới p95 `200 ms`

**Files:**
- Modify: `src/main/java/com/masterenglish/api/modules/practice/repository/PracticeSetRepository.java:78-148`
- Modify: `src/main/java/com/masterenglish/api/modules/practice/service/impl/PracticeCatalogServiceImpl.java:40-62`
- Test: `src/test/java/com/masterenglish/api/modules/practice/controller/PracticeSetCatalogTests.java`

**Interfaces:**
- Consumes: Schema `practice_sets`, `set_items`, `question_groups`, `questions`, `catalog_visible_items`.
- Produces: `PracticeSetRepository.findCatalogPage(...)` chạy 1 query duy nhất (hoặc không lặp lại `LEFT JOIN LATERAL` ở `countQuery`) trả đúng `totalElements` cho mọi trang.

- [ ] **Step 1: Thêm test phân trang rỗng và đa trang trong `PracticeSetCatalogTests`**

Bổ sung assertion kiểm tra `totalElements`, `totalPages`, và trang rỗng (`page=99`) trả đúng tổng hoặc danh sách rỗng mà không vỡ mapping.
Run: `.\gradlew.bat test --tests 'com.masterenglish.api.modules.practice.controller.PracticeSetCatalogTests' --no-daemon`
Expected: PASS với logic hiện tại (baseline).

- [ ] **Step 2: Loại bỏ duplicate `LEFT JOIN LATERAL` ở `findCatalogPage`**

Trong `PracticeSetRepository.java:78-148`, thay cặp query + `countQuery` (đang thực thi 2 lần lateral aggregate qua 200 câu hỏi) bằng một `CatalogPageRow` mở rộng `CatalogSummaryRow` có `long getTotalCount()` dùng `count(*) OVER()` (chỉ quét và join 1 lần), hoặc tách điều kiện `EXISTS` nhẹ hơn cho count; ở `PracticeCatalogServiceImpl.list`, chuyển sang `new PageImpl<>(content, pageable, total)` với fallback `total = 0` nếu danh sách trả về rỗng ở trang `0` (hoặc gọi `countCatalog` nhẹ khi trang `> 0` trả rỗng).

- [ ] **Step 3: Chạy `PracticeSetCatalogTests` để xác minh**

Run: `.\gradlew.bat test --tests 'com.masterenglish.api.modules.practice.controller.PracticeSetCatalogTests' --no-daemon`
Expected: PASS (`0` failures).

---

### Task 3: Giảm giữ Hikari connection và chi phí Jackson/JSONB cho `get_full` & `results` (p95 `< 200 ms`)

**Files:**
- Modify: `src/main/java/com/masterenglish/api/modules/results/service/impl/AttemptServiceImpl.java:220-225,380-415,586-620`
- Modify: `src/main/java/com/masterenglish/api/modules/results/repository/AttemptRepository.java:343-355`
- Modify: `src/main/java/com/masterenglish/api/modules/results/dto/response/ActiveAttemptResponse.java` (`MaterialResponse.body`)
- Modify: `src/main/java/com/masterenglish/api/modules/results/service/impl/ActiveAttemptMapper.java:154-193`
- Modify: `src/main/java/com/masterenglish/api/modules/results/service/impl/AttemptResultMapper.java:93-280`
- Modify: `src/main/java/com/masterenglish/api/modules/results/service/impl/SnapshotBuilder.java` (khớp `MaterialResponse.body`)
- Test: `src/test/java/com/masterenglish/api/modules/results/controller/MaterialBodyContractTests.java`, `PreSubmitLeakTests.java`, `DeepAntiLeakTests.java`, `RoundTripBudgetTests.java`, `AttemptGetTests.java`, `ResultsTests.java`

**Interfaces:**
- Consumes: `AttemptRepository` R1–R5 và Q1–Q5 projections; `TransactionTemplate tx` trong `AttemptServiceImpl`.
- Produces: `AttemptServiceImpl.get(...)` và `results(...)` nhả connection DB ngay sau khi nạp xong `Header/Groups/Questions/Options/Answers`; `MaterialResponse.body` giữ `JsonNode` trực tiếp để bỏ ~80 lần `convertValue(..., LinkedHashMap)` mỗi request Full Test; `findPublicQuestions` đọc `question_snapshot::text` trực tiếp không chạy `jsonb - 'meta' - 'legacy_backfill'` trên 200 row ở Postgres.

- [ ] **Step 1: Xác nhận kiểm thử hợp đồng JSON hiện tại pass trước khi refactor**

Run: `.\gradlew.bat test --tests 'com.masterenglish.api.modules.results.controller.MaterialBodyContractTests' --tests 'com.masterenglish.api.modules.results.controller.PreSubmitLeakTests' --tests 'com.masterenglish.api.m05.DeepAntiLeakTests' --no-daemon`
Expected: PASS.

- [ ] **Step 2: Đổi `MaterialResponse.body` sang `JsonNode` (hoặc `@JsonRawValue` string đã parse sẵn ở nguồn) để bỏ `convertValue`**

Cập nhật `ActiveAttemptResponse.MaterialResponse`, `ActiveAttemptMapper.toBody` (trả `body.isObject() ? body : objectMapper.createObjectNode()`), `SnapshotBuilder` và `AttemptResultMapper` tương ứng. Kiểm tra mọi test tạo `MaterialResponse` có cần chỉnh helper hay không.

- [ ] **Step 3: Tách DB read ra khỏi Jackson mapping trong `AttemptServiceImpl.get` và `results`**

Bỏ `@Transactional` bao trùm toàn method `get(...)` và `results(...)` trên `AttemptServiceImpl`; dùng `TransactionTemplate` (hoặc `readOnly = true` transaction ngắn khi không auto-submit) chỉ để fetch header + rows (và auto-submit khi overdue), rồi chạy `ActiveAttemptMapper.map(...)` / `AttemptResultMapper.map(...)` **bên ngoài** transaction để không giữ 1 trong 5 connection Hikari trong lúc parse 242 `JsonNode`.

- [ ] **Step 4: Bỏ `question_snapshot - 'meta' - 'legacy_backfill'` trong `AttemptRepository.findPublicQuestions`**

Đổi `AttemptRepository.java:349` sang `question_snapshot::text AS questionJson` vì `ActiveAttemptMapper` chỉ trích từng field công khai (và `SnapshotBuilder` hoặc mapper không bao giờ xuất `meta`/`legacy_backfill`).

- [ ] **Step 5: Chạy toàn bộ test đọc/anti-leak/budget của `results` và `m05`**

Run: `.\gradlew.bat spotlessCheck test --tests 'com.masterenglish.api.modules.results.*' --tests 'com.masterenglish.api.m05.*' --no-daemon`
Expected: PASS (`0` failures, `RoundTripBudgetTests` vẫn `<= 5` statements cho `getFullTest` và `results`).

---

### Task 4: Tối ưu `start_full` (`prepareSeal` + `SnapshotBuilder`) & giảm contention pool (p95 `< 800 ms`, `submit < 500 ms`)

**Files:**
- Modify: `src/main/java/com/masterenglish/api/modules/practice/service/impl/QuestionSelectionServiceImpl.java`
- Modify: `src/main/java/com/masterenglish/api/modules/results/service/impl/AttemptServiceImpl.java`
- Modify: `compose.benchmark.yaml:46` (tinh chỉnh `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` trong giới hạn `max_connections=30` nếu profiling Task 1 cho thấy pool wait vẫn là yếu tố chính)
- Test: `src/test/java/com/masterenglish/api/modules/practice/service/PrepareSealTests.java`, `PrepareSealConcurrencyTests.java`, `RepublishRegressionTests.java`, `RoundTripBudgetTests.java`, `StartConcurrencyTests.java`, `SubmitConcurrencyAndListenerTests.java`

**Interfaces:**
- Consumes: `QuestionSelectionServiceImpl.prepareSeal(UUID requestId, SealRequest request)` và `SnapshotBuilder.build(...)`.
- Produces: Lượt `start` cho `PRACTICE_SET` giảm mạnh thời gian CPU parse/validate trùng lặp và thời gian giữ transaction/row lock.

- [ ] **Step 1: Bổ sung test hồi quy cho cache/validation khi set được republish hoặc câu hỏi con bị archive**

Trong `RepublishRegressionTests.java` (hoặc `PrepareSealTests.java`), đảm bảo có test: (a) start đề `PRACTICE_SET`, (b) archive một câu hỏi thuộc đề hoặc republish set với nội dung mới, (c) start lại cùng `practiceSetId` phải phản ánh ngay trạng thái ẩn/revision mới, không trả dữ liệu cache cũ.
Run: `.\gradlew.bat test --tests 'com.masterenglish.api.modules.practice.controller.RepublishRegressionTests' --no-daemon`
Expected: PASS.

- [ ] **Step 2: Tránh re-validate cấu trúc lặp lại trên `revision_id` bất biến và tách bớt việc nặng khỏi write tx**

Tùy kết quả đo ở Task 1:
- Trong `QuestionSelectionServiceImpl`: chỉ chạy `SourceIntegrityValidator` nặng cho mỗi `(practiceSetId, setRevisionId)` hoặc từng unit `revision_id` đã từng hợp lệ một lần (dùng bounded in-memory cache các `revisionId` đã qua structural check, **không bao giờ cache `visible` hoặc nội dung mutable** — SQL vẫn kiểm `catalog_visible_items` + `FOR SHARE` mỗi lượt `start`).
- Trong `AttemptServiceImpl.doStart`: rút ngắn transaction ghi nếu hợp lý (giữ nguyên `attempts_c2`, `MAX_OPEN_ATTEMPTS`, `FOR SHARE` invariant trong cùng boundary theo `ADR`), đồng thời tinh chỉnh `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` (ví dụ `8` thay vì `5` khi `postgres.max_connections=30`) nếu Task 1 xác nhận pool wait góp phần gây p95 cao.

- [ ] **Step 3: Chạy lại các test concurrency, seal và budget**

Run: `.\gradlew.bat spotlessCheck test --tests 'com.masterenglish.api.modules.practice.*' --tests 'com.masterenglish.api.m05.*' --tests 'com.masterenglish.api.modules.results.service.StartConcurrencyTests' --no-daemon`
Expected: PASS (`0` failures, `RoundTripBudgetTests.startFullTest <= 15`).

---

### Task 5: Chạy lại k6 Benchmark, kiểm định `docker build .` & cập nhật báo cáo sign-off

**Files:**
- Modify: `docs/m05/03-benchmark-and-signoff.md`
- Verify: `compose.benchmark.yaml`, `scripts/benchmark/m05.js`, `scripts/benchmark/collect-metrics.ps1`, `scripts/benchmark/count-roundtrips.ps1`, `.github/workflows/ci.yml`

**Interfaces:**
- Consumes: Toàn bộ thay đổi từ Task 1–4.
- Produces: Số liệu benchmark mới đạt toàn bộ ngưỡng p95, image Docker build sạch, toàn bộ CI checks xanh.

- [ ] **Step 1: Dựng stack `compose.benchmark.yaml`, seed Full Test và chạy k6 + thu thập metrics**

Chạy luồng benchmark chuẩn trên `compose.benchmark.yaml` (`web` + `api` + `postgres` + `k6`), chạy `count-roundtrips.ps1` và `collect-metrics.ps1`.
Expected:
- `catalog` p95 `< 200 ms`
- `start_full` p95 `< 800 ms`
- `get_full` p95 `< 200 ms`
- `results` p95 `< 200 ms`
- `submit` p95 `< 500 ms`
- `no_5xx == 1`, `expected_status == 1`, `gzip_full == 1`, `hikaricp.connections.timeout == 0`, `OOMKilled == false`.

- [ ] **Step 2: Cập nhật `docs/m05/03-benchmark-and-signoff.md`**

Ghi lại kết quả đo thực tế mới (môi trường, bảng p50/p95/p99, SQL round-trips, RAM/CPU/Hikari, và trạng thái sign-off mới).

- [ ] **Step 3: Chạy toàn bộ cổng kiểm tra giống CI trước khi mở PR**

Run:
1. `.\gradlew.bat spotlessCheck check bootJar --no-daemon`
2. `python -B -m unittest discover -s scripts/pronunciation -p 'test_*.py' -v`
3. `docker build .`
4. `git diff --exit-code cfacf8c -- src/main/resources/db/migration/V1__* src/main/resources/db/migration/V2__* ... V13 V16 V17` (đối chiếu đúng lệnh immutability trong `.github/workflows/ci.yml`)
Expected: Tất cả lệnh exit `0`, toàn bộ test active pass (`0` failures, `0` errors).

- [ ] **Step 4: Commit sạch, push `feat/m05-toeic` và tạo PR vào `main`**

Sau khi người dùng xác nhận commit, rà lại `git status`, `git diff --cached`, `git log -n 5`, push nhánh và tạo PR.
