# Nghiệm thu M07 trên máy phát triển

Ngày 01/12/2026 (giờ Việt Nam), M07 được kiểm thử cục bộ trên nền `main` tại API `599ea088` và Web `63ec0430`. Hai commit nền đã được đối chiếu trực tiếp với GitHub.

## Kết quả theo chức năng

| Chức năng | Điểm xác minh |
| --- | --- |
| M07.01 — Hỏi tại câu đã nộp | Review gửi attemptId, snapshotId, intent và language sau thao tác của learner. API từ chối attempt đang làm, bị bỏ dở và sai chủ sở hữu. |
| M07.02 — Trusted context | Results đọc một question snapshot cùng option, answer và group đã seal. Content duyệt cây revision và kiểm tra quyền xử lý của nguồn trước khi gửi, khi replay và khi feedback. Legacy thiếu provenance bị chặn. Ca tích hợp tái xuất bản câu hỏi xác nhận Tutor vẫn đọc nội dung cũ, điểm và sổ lỗi sai giữ nguyên. |
| M07.03 — Sinh lời giải | Module Spring gọi port Java với prompt phiên bản hóa. Ledger giữ chỗ trước dispatch. Giới hạn đồng thời, timeout, khóa idempotency và UNCERTAIN xử lý lỗi mạng. Adapter dùng HTTP server loopback trong kiểm thử. |
| M07.04 — Giải thích | Validator kiểm tra cấu trúc, nhãn, tham chiếu dẫn chứng, giới hạn dữ liệu và mâu thuẫn đáp án có thể phát hiện theo quy tắc. UI giữ lời giải chuẩn ở review, render lời giải bổ sung bằng text. Độ đúng sư phạm còn cần đánh giá độc lập. |
| M07.05 — Gợi ý | Grammar và Vocabulary tìm học liệu từ metadata snapshot, lọc visibility trước khi trả ID. Playwright kiểm tra điều hướng đến lesson và deck mục tiêu ở hai kích thước màn hình. |
| M07.06 — Feedback | Learner có thể đánh dấu hữu ích/chưa hữu ích. API upsert theo request, xác minh owner và quyền hiện hành. |

## Trạng thái công việc

| Task | Sản phẩm và phạm vi kiểm chứng |
| --- | --- |
| T0 | [Khảo sát và gap](00-ai-tutor-research-and-gap-report.md), [ADR](01-architecture-decisions.md), [schema](02-ai-tutor-json-schemas-v1.md), [API contract](CONTRACT.md) và [brief T0–T7](IMPLEMENTATION_PLAN.md). |
| T1 | Query Results và Content đồng bộ cho một snapshot. Kiểm tra trạng thái, ownership, provenance, quyền nguồn và dependency. |
| T2 | Module aitutor, port Java, deterministic mock, adapter HTTP và các ca transport chạy trên loopback. |
| T3 | Flyway V33 thêm quyền nguồn, ai_requests, ai_feedback, ai_quota_policies và view ai_daily_usage. Feature flag mặc định tắt. Quota tính theo ngày UTC và đơn vị micro-USD. |
| T4 | Prompt router cho Grammar, Vocabulary và TOEIC, structured output, API explain/status/read và validation. |
| T5 | Recommendation từ ID có thật, kiểm tra quyền đọc lại, feedback theo người dùng. |
| T6 | Web review, trang chọn bài đã nộp, trạng thái lỗi, retry/replay, admin flag và quota. |
| T7 | Kiểm thử trên máy, evaluation mock và đo Practice/Results. Các bước staging, live provider, đánh giá chuyên môn và phê duyệt production còn mở. |

## Mức nghiệm thu

| Mức | Bằng chứng |
| --- | --- |
| Code-ready | M07.01–M07.06 có mã, migration và hợp đồng trong hai repo. |
| Mock end-to-end verified | Edge đăng nhập rồi nhận giải thích và gửi feedback qua Pages, Spring và PostgreSQL cục bộ. |
| Real-provider verified | Chờ cấu hình model và quyền gọi tại staging. Adapter đã qua kiểm thử HTTP loopback. |
| Production-ready | Chờ đánh giá chuyên môn, benchmark SLO, rà soát xử lý học liệu và phê duyệt rollout. |

## Build và kiểm thử

- Web qua `npm run lint`, 269/269 unit tests và kiểm tra TypeScript khi build. `npm run build:pages` tạo 22 trang static. Standalone build qua `npm run build -- --webpack` với `BACKEND_URL` cục bộ.
- Playwright đạt 92/92 ca trong 6,2 phút. Ca M07 kiểm tra lại cùng khóa sau lỗi mạng, render output bằng văn bản, feedback và deep-link đến bài học và bộ từ. Next dùng Webpack trên Windows.

- API qua `gradlew.bat spotlessCheck check bootJar --no-daemon` trong 26 phút 22 giây. Báo cáo Gradle có 1.163 ca, 1.156 đạt, 0 lỗi và 7 ca đã được đánh dấu `@Disabled` từ trước trong `ProposedDatabaseSchemaTests`. Migration AI mang số V31 ở lượt kiểm chứng bản M07 độc lập này. Migration và nâng cấp các baseline đã chạy trong bộ test Flyway hiện hành. Hai test đóng gói pronunciation đã đạt.
- Edge mở Pages export cục bộ, đăng nhập qua Pages Function, gọi Spring qua cầu TLS loopback, nhận `SUCCEEDED` và gửi feedback HTTP 204. Spring test xác nhận PostgreSQL có đúng một feedback hữu ích của tài khoản fixture. MockMvc ban đầu thay cookie CSRF repository của bài test. Fixture khôi phục cấu hình giống runtime trước khi mở trình duyệt.
- Sau khi bổ sung ca tái xuất bản và định tuyến prompt theo dạng câu TOEIC, bộ M07 cùng các ca Flyway, Admin và ranh giới module liên quan đạt 95/95. Bản cuối qua Spotless, tạo lại bootJar và chạy lại thành công luồng Edge qua Pages. Thư mục biên dịch tạm khiến ArchUnit nhận cả lớp test. Lượt xác minh cuối giữ thư mục biên dịch chuẩn của Gradle và chỉ chuyển báo cáo sang `build/test-results/m07-final`.

## Đánh giá và tác động lên Practice/Results

Harness `synthetic-v1` dùng prompt `aitutor-v1` và model `evaluation-mock-v1`. Ba fixture Grammar, TOEIC Part 2 và Part 7 chạy với A, B và C. 9/9 phản hồi là JSON object và có nhãn phương án đúng tập. 6/6 biến thể B/C khớp nhãn đáp án và qua validator. A thiếu đáp án tham chiếu nên không có phép đo consistency. Các lượt chạy đo 0–3 ms mỗi lượt, với 0 token và 0 micro-USD theo cách mock báo usage. Xem [dataset và rubric](03-offline-evaluation-v1.md).

Phép đo từ lượt kiểm tra cuối qua Spring MockMvc và PostgreSQL Testcontainers. Mỗi pha đọc 12 Results đã nộp và 12 Practice đang làm, mỗi bài có một câu. Cả hai endpoint trả 200 trong mọi mẫu. JVM đo CPU process, heap và số thread. Hikari đo kết nối active giữa các lượt lấy dữ liệu.

| Pha | Results median / max | Practice median / max | CPU trong pha | Heap | Thread | Hikari active cao nhất giữa các lượt đọc |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Baseline | 13,78 / 28,35 ms | 12,75 / 22,20 ms | 515 ms | 484 MiB | 53 | 0 |
| Một mock provider đang chờ | 11,62 / 14,26 ms | 11,25 / 13,32 ms | 828 ms | 492 MiB | 54 | 1 |

Test xác nhận không có transaction active trên thread gọi provider. Các pha chạy nối tiếp trong JVM đang khởi động và có thể chịu hiệu ứng warmup. Đây là số liệu smoke để kiểm tra đường thực thi khi provider bị giữ. Đo trên EC2, peak RSS, HTTP pool của provider thật và p95 dưới tải đại diện thuộc vòng staging.

## Rà soát an toàn tại máy phát triển

API chỉ xây prompt từ snapshot với quyền và license hiện hành. Chạy thử các đường từ chối khi chưa đăng nhập, sai owner, chưa nộp, snapshot khác, revoke, thiếu quyền nguồn, input có dấu hiệu bí mật, output mâu thuẫn đáp án, chứng cứ tự tạo, lỗi provider, retry trùng và đo accounting khi kết quả mơ hồ. Cấu hình provider chỉ có ở backend. Kiểm tra vòng đời phiên và render text ở web. Điểm phải xác minh ở staging gồm điều khoản xử lý, dữ liệu đầu vào đã được duyệt, timeout xuyên proxy, privacy review và chi phí theo hóa đơn.

## Điều kiện trước rollout

[Hướng dẫn vận hành](DEPLOYMENT.md) có cấu hình mock, cấp quyền theo nguồn, lệnh chạy xuyên hai repo, cấu hình model/chi phí ở staging, quy trình bật flag và rollback. Khi hết lease sau dispatch, đối soát ledger với hóa đơn provider. Khi chưa rõ quyền xử lý học liệu, chỉ dùng nội dung synthetic hoặc đã được duyệt. Chất lượng tiếng Anh, groundedness, tác động trên EC2 và mục tiêu p95 của M05 cần nghiệm thu với dữ liệu, model và tải đại diện. Phiên này chỉ sử dụng máy phát triển và không gửi request đến LLM bên ngoài.

## Danh sách tệp theo repository

### masterenglish-api (91 tệp)

```text
.env.example
docs/m07/00-ai-tutor-research-and-gap-report.md
docs/m07/01-architecture-decisions.md
docs/m07/02-ai-tutor-json-schemas-v1.md
docs/m07/03-offline-evaluation-v1.md
docs/m07/CONTRACT.md
docs/m07/DEPLOYMENT.md
docs/m07/IMPLEMENTATION_PLAN.md
docs/m07/VERIFICATION.md
docs/m07/tasks/T0.md
docs/m07/tasks/T1.md
docs/m07/tasks/T2.md
docs/m07/tasks/T3.md
docs/m07/tasks/T4.md
docs/m07/tasks/T5.md
docs/m07/tasks/T6.md
docs/m07/tasks/T7.md
src/main/java/com/masterenglish/api/common/ai/AiGeneration.java
src/main/java/com/masterenglish/api/common/ai/package-info.java
src/main/java/com/masterenglish/api/common/error/ErrorCode.java
src/main/java/com/masterenglish/api/common/events/AiTutorEvents.java
src/main/java/com/masterenglish/api/common/events/ContentEvents.java
src/main/java/com/masterenglish/api/common/events/GrammarEvents.java
src/main/java/com/masterenglish/api/common/events/ResultsEvents.java
src/main/java/com/masterenglish/api/common/events/VocabularyEvents.java
src/main/java/com/masterenglish/api/config/AiConfiguration.java
src/main/java/com/masterenglish/api/config/AiProperties.java
src/main/java/com/masterenglish/api/infrastructure/ai/AiTutorOutputSchema.java
src/main/java/com/masterenglish/api/infrastructure/ai/DeterministicMockAiGeneration.java
src/main/java/com/masterenglish/api/infrastructure/ai/DisabledAiGeneration.java
src/main/java/com/masterenglish/api/infrastructure/ai/OpenAiCompatibleAiGeneration.java
src/main/java/com/masterenglish/api/modules/admin/controller/AdminSystemController.java
src/main/java/com/masterenglish/api/modules/admin/repository/FeatureFlagRepository.java
src/main/java/com/masterenglish/api/modules/admin/service/AdminSystemService.java
src/main/java/com/masterenglish/api/modules/admin/service/impl/AdminSystemServiceImpl.java
src/main/java/com/masterenglish/api/modules/aitutor/controller/AiTutorController.java
src/main/java/com/masterenglish/api/modules/aitutor/dto/request/ExplainQuestionRequest.java
src/main/java/com/masterenglish/api/modules/aitutor/dto/request/TutorFeedbackRequest.java
src/main/java/com/masterenglish/api/modules/aitutor/dto/response/TutorResultResponse.java
src/main/java/com/masterenglish/api/modules/aitutor/dto/response/TutorStatusResponse.java
src/main/java/com/masterenglish/api/modules/aitutor/entity/TutorCall.java
src/main/java/com/masterenglish/api/modules/aitutor/entity/TutorQuota.java
src/main/java/com/masterenglish/api/modules/aitutor/package-info.java
src/main/java/com/masterenglish/api/modules/aitutor/repository/TutorCallRepository.java
src/main/java/com/masterenglish/api/modules/aitutor/repository/TutorQuotaRepository.java
src/main/java/com/masterenglish/api/modules/aitutor/service/AiTutorService.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/AiOutputValidator.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/AiPromptBuilder.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/AiRequestLedger.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/AiTutorServiceImpl.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/TutorBudget.java
src/main/java/com/masterenglish/api/modules/content/repository/ContentRevisionRepository.java
src/main/java/com/masterenglish/api/modules/content/service/ContentQueryService.java
src/main/java/com/masterenglish/api/modules/content/service/impl/ContentEventHandler.java
src/main/java/com/masterenglish/api/modules/content/service/impl/ContentQueryServiceImpl.java
src/main/java/com/masterenglish/api/modules/grammar/repository/GrammarLessonRepository.java
src/main/java/com/masterenglish/api/modules/grammar/service/GrammarQueryService.java
src/main/java/com/masterenglish/api/modules/grammar/service/impl/GrammarEventHandler.java
src/main/java/com/masterenglish/api/modules/grammar/service/impl/GrammarQueryServiceImpl.java
src/main/java/com/masterenglish/api/modules/results/repository/AttemptRepository.java
src/main/java/com/masterenglish/api/modules/results/service/impl/ResultsEventHandler.java
src/main/java/com/masterenglish/api/modules/results/service/impl/TutorContextService.java
src/main/java/com/masterenglish/api/modules/vocabulary/repository/DeckRepository.java
src/main/java/com/masterenglish/api/modules/vocabulary/service/VocabularyQueryService.java
src/main/java/com/masterenglish/api/modules/vocabulary/service/impl/VocabularyEventHandler.java
src/main/java/com/masterenglish/api/modules/vocabulary/service/impl/VocabularyQueryServiceImpl.java
src/main/resources/application-local.properties
src/main/resources/application.properties
src/main/resources/db/migration/V33__ai_tutor.sql
src/main/resources/prompts/aitutor/grammar-v1.txt
src/main/resources/prompts/aitutor/system-v1.txt
src/main/resources/prompts/aitutor/toeic-listening-v1.txt
src/main/resources/prompts/aitutor/toeic-part1-v1.txt
src/main/resources/prompts/aitutor/toeic-part2-v1.txt
src/main/resources/prompts/aitutor/toeic-part5-v1.txt
src/main/resources/prompts/aitutor/toeic-reading-v1.txt
src/main/resources/prompts/aitutor/vocabulary-v1.txt
src/test/java/com/masterenglish/api/ArchitectureTests.java
src/test/java/com/masterenglish/api/MediaDatabaseMigrationTests.java
src/test/java/com/masterenglish/api/VocabularyUpgradeTests.java
src/test/java/com/masterenglish/api/common/error/BusinessErrorContractTests.java
src/test/java/com/masterenglish/api/config/AiPropertiesTests.java
src/test/java/com/masterenglish/api/infrastructure/ai/OpenAiCompatibleAiGenerationTests.java
src/test/java/com/masterenglish/api/modules/admin/controller/AdminApiIntegrationTests.java
src/test/java/com/masterenglish/api/modules/admin/service/AdminServiceUnitTests.java
src/test/java/com/masterenglish/api/modules/aitutor/AiTutorIntegrationTests.java
src/test/java/com/masterenglish/api/modules/aitutor/evaluation/AiTutorEvaluationHarnessTests.java
src/test/java/com/masterenglish/api/modules/aitutor/service/impl/AiPromptAndOutputTests.java
src/test/java/com/masterenglish/api/modules/content/service/impl/ContentQueryServiceImplTests.java
src/test/java/com/masterenglish/api/modules/content/service/impl/TutorProcessingPermissionIntegrationTests.java
src/test/java/com/masterenglish/api/modules/results/service/impl/TutorContextServiceTests.java
```

### masterenglish-web (22 tệp)

```text
e2e/ai-tutor.spec.ts
eslint.config.mjs
scripts/acceptance/m07-browser.mjs
src/features/admin/components/admin-system.tsx
src/features/admin/components/system/ai-quota-policy.tsx
src/features/admin/components/system/feature-flags-panel.tsx
src/features/admin/hooks/use-admin-system.ts
src/features/admin/lib/admin-client.test.ts
src/features/admin/lib/admin-client.ts
src/features/admin/lib/admin-validation.ts
src/features/admin/lib/ai-admin-client.ts
src/features/admin/types/system-policy.ts
src/features/ai-tutor/components/ai-tutor-question.tsx
src/features/ai-tutor/index.ts
src/features/ai-tutor/lib/ai-tutor-client.test.ts
src/features/ai-tutor/lib/ai-tutor-client.ts
src/features/ai-tutor/types/ai-tutor.ts
src/features/learning/components/ai-tutor-preview.tsx
src/features/practice/components/attempt-review.tsx
src/features/practice/components/questions.tsx
src/features/practice/styles/practice.css
src/features/results/components/results-page.tsx
```

## Đồng bộ Backend M06 vào M07

- Nhánh kiểm tra là `m7`, HEAD trước merge `a6004434`. Merge nhận `effa234` và `9e881a75` từ `origin/dev`. Nhánh backup là `backup/m7-before-dev-sync`.
- `ResultsEventHandler.java` xử lý cả yêu cầu lịch sử chấm điểm của M06 và yêu cầu ngữ cảnh snapshot của Tutor. Hợp đồng lỗi và query tự hợp nhất được đối chiếu với hai nhánh.
- `MediaDatabaseMigrationTests.java` giữ kiểm tra checksum, Hibernate validation và ràng buộc nâng cấp. Baseline kiểm tra có thêm ba migration, đạt version 33 sau tổng cộng 16 migration trong hai ca nâng cấp.
- V31 và V32 của M06 giữ nguyên. Migration Tutor đổi sang `V33__ai_tutor.sql` với nội dung nguyên vẹn. DB demo riêng giữ lịch sử V31 của bản M07 độc lập và tiếp tục chạy artifact cũ. Xem [điều kiện nâng cấp](DEPLOYMENT.md).
- Lượt tập trung đầu phát hiện phép so sánh mảng JDBC trong ca V32 → V33 so sánh đối tượng thay vì nội dung. Ca này nay so sánh toàn bộ bản ghi PostgreSQL dưới dạng JSON và đã đạt.
- Quality gate `gradlew.bat spotlessCheck check bootJar --no-daemon` đạt trong 32 phút 06 giây, sau khi áp dụng Spotless. Gradle ghi 1.190 ca, 1.182 đạt, 0 lỗi và 8 bỏ qua. Bảy ca thuộc `ProposedDatabaseSchemaTests` đã bị vô hiệu hóa từ trước. Smoke trình duyệt M07 cần cờ opt-in và nằm ngoài lượt Backend này.
- Kiểm chứng PostgreSQL trên DB mới, nâng cấp từ V30 và nâng cấp riêng V32 của M06 → V33. Ca V32 → V33 giữ nguyên projection, sổ xử lý và điểm. Ca luyện lại từ M06 kiểm tra `MISTAKES`, chặn Tutor trước submit, xử lý thành công bằng mock sau submit, bảo toàn kết quả và ghi feedback.
- Fetch sau kiểm thử xác nhận GitHub vẫn ở `origin/dev` `9e881a75` và `origin/m7` `a6004434`. Merge đang chờ commit trên `m7`.

<details>
<summary>Tệp thay đổi so với HEAD m7 trước merge</summary>

```text
M	README.md
M	docs/database/DATA_DICTIONARY.md
M	docs/database/SCHEMA_CONTRACTS.md
A	docs/m06/00-spec.md
A	docs/m06/01-api-contract.md
A	docs/m06/02-acceptance-evidence.md
M	docs/m07/00-ai-tutor-research-and-gap-report.md
M	docs/m07/DEPLOYMENT.md
M	docs/m07/VERIFICATION.md
M	docs/m07/tasks/T3.md
M	docs/practice/CONTRACT.md
A	docs/superpowers/plans/2026-11-29-m06-results.md
M	src/main/java/com/masterenglish/api/common/error/ErrorCode.java
M	src/main/java/com/masterenglish/api/common/events/LearningEvents.java
M	src/main/java/com/masterenglish/api/common/events/PracticeEvents.java
M	src/main/java/com/masterenglish/api/common/events/ResultsEvents.java
A	src/main/java/com/masterenglish/api/common/web/PersonalResultsCacheFilter.java
A	src/main/java/com/masterenglish/api/modules/learning/controller/MistakeController.java
A	src/main/java/com/masterenglish/api/modules/learning/dto/request/MistakeQuery.java
A	src/main/java/com/masterenglish/api/modules/learning/dto/response/MistakeResponse.java
M	src/main/java/com/masterenglish/api/modules/learning/entity/MistakeRecord.java
M	src/main/java/com/masterenglish/api/modules/learning/repository/MistakeRecordRepository.java
A	src/main/java/com/masterenglish/api/modules/learning/service/MistakeService.java
A	src/main/java/com/masterenglish/api/modules/learning/service/MistakeSourceService.java
A	src/main/java/com/masterenglish/api/modules/learning/service/impl/MistakeProjection.java
A	src/main/java/com/masterenglish/api/modules/learning/service/impl/MistakeProjectionService.java
M	src/main/java/com/masterenglish/api/modules/learning/service/impl/MistakeRecordListener.java
A	src/main/java/com/masterenglish/api/modules/learning/service/impl/MistakeServiceImpl.java
A	src/main/java/com/masterenglish/api/modules/learning/service/impl/MistakeSourceEventHandler.java
A	src/main/java/com/masterenglish/api/modules/learning/service/impl/MistakeSourceServiceImpl.java
M	src/main/java/com/masterenglish/api/modules/practice/repository/QuestionRepository.java
M	src/main/java/com/masterenglish/api/modules/practice/service/QuestionSelectionService.java
M	src/main/java/com/masterenglish/api/modules/practice/service/impl/PracticeEventHandler.java
M	src/main/java/com/masterenglish/api/modules/practice/service/impl/QuestionSelectionServiceImpl.java
M	src/main/java/com/masterenglish/api/modules/results/controller/AttemptController.java
M	src/main/java/com/masterenglish/api/modules/results/controller/AttemptStatisticsController.java
A	src/main/java/com/masterenglish/api/modules/results/dto/request/AttemptHistoryQuery.java
A	src/main/java/com/masterenglish/api/modules/results/dto/request/ResultsReportQuery.java
M	src/main/java/com/masterenglish/api/modules/results/dto/request/SourceRequest.java
M	src/main/java/com/masterenglish/api/modules/results/dto/response/ActiveAttemptResponse.java
M	src/main/java/com/masterenglish/api/modules/results/dto/response/AttemptSummaryResponse.java
A	src/main/java/com/masterenglish/api/modules/results/dto/response/PartStatisticsResponse.java
A	src/main/java/com/masterenglish/api/modules/results/dto/response/StatisticsCountsResponse.java
A	src/main/java/com/masterenglish/api/modules/results/dto/response/StatisticsFiltersResponse.java
A	src/main/java/com/masterenglish/api/modules/results/dto/response/StatisticsOverviewResponse.java
A	src/main/java/com/masterenglish/api/modules/results/dto/response/StatisticsPeriodResponse.java
A	src/main/java/com/masterenglish/api/modules/results/dto/response/StatisticsTrendsResponse.java
M	src/main/java/com/masterenglish/api/modules/results/dto/response/TopicStatisticsResponse.java
M	src/main/java/com/masterenglish/api/modules/results/repository/AttemptRepository.java
A	src/main/java/com/masterenglish/api/modules/results/repository/GradedQuestionHistoryRepository.java
A	src/main/java/com/masterenglish/api/modules/results/repository/ResultsReportRepository.java
M	src/main/java/com/masterenglish/api/modules/results/service/AttemptService.java
A	src/main/java/com/masterenglish/api/modules/results/service/GradedQuestionHistoryService.java
A	src/main/java/com/masterenglish/api/modules/results/service/ResultsReportService.java
M	src/main/java/com/masterenglish/api/modules/results/service/impl/ActiveAttemptMapper.java
M	src/main/java/com/masterenglish/api/modules/results/service/impl/AttemptResultMapper.java
M	src/main/java/com/masterenglish/api/modules/results/service/impl/AttemptServiceImpl.java
M	src/main/java/com/masterenglish/api/modules/results/service/impl/AttemptStatisticsServiceImpl.java
A	src/main/java/com/masterenglish/api/modules/results/service/impl/GradedQuestionHistoryServiceImpl.java
M	src/main/java/com/masterenglish/api/modules/results/service/impl/RequestHasher.java
M	src/main/java/com/masterenglish/api/modules/results/service/impl/ResultsEventHandler.java
A	src/main/java/com/masterenglish/api/modules/results/service/impl/ResultsQueryWindow.java
A	src/main/java/com/masterenglish/api/modules/results/service/impl/ResultsReportServiceImpl.java
M	src/main/java/com/masterenglish/api/modules/results/service/impl/SnapshotBuilder.java
A	src/main/resources/db/migration/V31__extend_m06_mistakes.sql
A	src/main/resources/db/migration/V32__backfill_m06_mistake_projection.sql
R100	src/main/resources/db/migration/V31__ai_tutor.sql	src/main/resources/db/migration/V33__ai_tutor.sql
M	src/test/java/com/masterenglish/api/MediaDatabaseMigrationTests.java
M	src/test/java/com/masterenglish/api/VocabularyUpgradeTests.java
M	src/test/java/com/masterenglish/api/common/error/BusinessErrorContractTests.java
M	src/test/java/com/masterenglish/api/infrastructure/events/EventPublicationStarvationTests.java
M	src/test/java/com/masterenglish/api/m05/PracticeEventsSurfaceTests.java
M	src/test/java/com/masterenglish/api/m05/RoundTripBudgetTests.java
M	src/test/java/com/masterenglish/api/m05/SubmitConcurrencyAndListenerTests.java
A	src/test/java/com/masterenglish/api/m06/M06MistakeApiTests.java
A	src/test/java/com/masterenglish/api/m06/M06ReportBudgetTests.java
A	src/test/java/com/masterenglish/api/m06/M06UpgradeTests.java
M	src/test/java/com/masterenglish/api/modules/aitutor/AiTutorIntegrationTests.java
M	src/test/java/com/masterenglish/api/modules/learning/MistakeRecordConcurrencyTests.java
M	src/test/java/com/masterenglish/api/modules/learning/MistakeRecordEventIntegrationTests.java
M	src/test/java/com/masterenglish/api/modules/learning/MistakeRecordMigrationTests.java
A	src/test/java/com/masterenglish/api/modules/learning/service/impl/MistakeProjectionTests.java
M	src/test/java/com/masterenglish/api/modules/learning/service/impl/MistakeRecordListenerTests.java
A	src/test/java/com/masterenglish/api/modules/practice/service/impl/MistakeSealLimitTests.java
M	src/test/java/com/masterenglish/api/modules/results/controller/AttemptHistoryTests.java
M	src/test/java/com/masterenglish/api/modules/results/service/impl/AttemptHistoryUnitTests.java
M	src/test/java/com/masterenglish/api/modules/results/service/impl/AttemptServiceImplTests.java
M	src/test/java/com/masterenglish/api/modules/results/service/impl/RequestHasherTests.java
A	src/test/java/com/masterenglish/api/modules/results/service/impl/ResultsQueryWindowTests.java
A	src/test/java/com/masterenglish/api/modules/results/service/impl/ResultsTrendTests.java
A	src/test/resources/db/m06/m06_history_scale.sql
```

</details>

## Backend remediation R1–R5

Bằng chứng của working tree remediation tính từ baseline `35204d268f24c9095e448a6e284c3ad7744f2f2e` được lưu tại [R5 Backend Verification](remediation/R5-backend-verification.md). Các kết quả bên trên thuộc các đợt kiểm thử trước.

## Đồng bộ Backend M03 vào M07

- Backend `m7` ở `7c651fcd` đã nhận `origin/dev` `b8ff69ca` vào index của bản merge. Ca tích hợp mới kiểm tra Vocabulary Practice ở đủ bốn mode, giới hạn cho câu nghe, gợi ý theo `wordSenseId`, và bảo toàn dữ liệu học tập.
- Quality gate backend ngày 02/12/2026 đạt trong 33 phút 34 giây. Trong 1.222 ca có 1.214 đạt, 0 lỗi và 8 skip theo cấu hình có sẵn. Xem SHA, Git, kết quả kiểm thử và danh sách tệp tại [R6](remediation/R6-m03-integration-sync.md).
